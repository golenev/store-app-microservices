package com.shop.warehouse.pyramid.api_database;

import com.shop.warehouse.client.TariffClient;
import com.shop.warehouse.dto.Line;
import com.shop.warehouse.exception.DeliveryException;
import com.shop.warehouse.model.ProductType;
import com.shop.warehouse.service.DeliveryPricingService;
import com.shop.warehouse.service.DeliveryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.*;

/** Проверяет обработку входного JSON и зафиксированные последствия в PostgreSQL. Брокер не участвует. */
@Tag("component-integration")
@ResourceLock("warehouse-pricing-queue")
@WebAppConfiguration
@SpringJUnitConfig(WarehouseApiDatabaseConfig.class)
class DeliveryPersistenceTest {
    @Autowired private DeliveryService deliveries;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private Clock clock;

    private final String delivery = "D-" + UUID.randomUUID();
    private final String topic = "delivery-" + UUID.randomUUID();
    private final String product = "b" + UUID.randomUUID().toString().substring(1);
    private final String first = line("L-1", product, 3);

    /** Убирает только данные своей поставки и координаты своей диагностики. Номера приёмки не переиспользуются. */
    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM delivery_diagnostics WHERE topic=?", topic);
        for (String table : List.of("warehouse_outbox", "received_events", "delivery_items", "deliveries")) {
            jdbc.update("DELETE FROM " + table + " WHERE store_id='S-1' AND delivery_id=?", delivery);
        }
    }

    /**
     * П1. Component-Integration (PostgreSQL в контейнере). Удерживаем первую приёмку и ждём блокировки повтора.
     * После фиксации у обеих попыток один номер, 3 единицы и одно событие на отправку.
     */
    @Test
    void concurrentReplayKeepsOriginalSequence() throws Exception {
        String raw = event(first);
        try (var executor = Executors.newSingleThreadExecutor()) {
            var replay = new TransactionTemplate(transactions).execute(transaction -> {
                int pid = jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class);
                deliveries.receive(topic, 0, 1, "S-1", raw);
                long initial = deliveries.view("S-1", delivery).deliverySequence();
                var second = executor.submit(() -> {
                    deliveries.receive(topic, 0, 2, "S-1", raw);
                    return deliveries.view("S-1", delivery).deliverySequence() == initial;
                });
                await().atMost(Duration.ofSeconds(8)).until(() -> jdbc.queryForObject(
                        "SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                        Boolean.class, pid));
                return second;
            });
            assertThat(replay.get(10, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM received_events WHERE delivery_id=?", Integer.class, delivery))
                .isEqualTo(1);
        var work = deliveries.claimPricing().orElseThrow();
        assertThat(work.items()).extracting(Line::quantity).containsExactly(3);
        assertThat(deliveries.post(work, List.of(priced(work.items().getFirst(), "0.200000", "120.00", 1)))).isTrue();
        assertThat(deliveries.claimPricing()).isEmpty();
        assertThat(eventCount()).isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM delivery_diagnostics WHERE topic=?", Integer.class, topic)).isZero();
    }

    /**
     * П1. Component-Integration (PostgreSQL в контейнере). Принимаем 3 единицы, затем присылаем 7 с тем же номером.
     * Только чтение после отказа покажет, остались ли 3 и сохранилась ли причина конфликта.
     */
    @Test
    void conflictingReceiptKeepsFirstQuantity() {
        deliveries.receive(topic, 0, 1, "S-1", event(first));
        var original = deliveries.view("S-1", delivery);
        deliveries.receive(topic, 0, 2, "S-1", event(line("L-1", product, 7)));

        assertThat(deliveries.view("S-1", delivery)).isEqualTo(original);
        assertThat(original.items().getFirst().quantity()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT code FROM delivery_diagnostics WHERE topic=? AND kafka_offset=2",
                String.class, topic)).isEqualTo("DELIVERY_CONTENT_CONFLICT");
    }

    /**
     * П2. Component-Integration (PostgreSQL в контейнере). Проверяем отказ при повторе UUID. Если сервис успел
     * сохранить первый товар, у отклонённой поставки останется лишняя строка.
     */
    @Test
    void duplicateProductPersistsRejection() {
        deliveries.receive(topic, 0, 1, "S-1", event(first, line("L-2", product.toUpperCase(Locale.ROOT), 1)));

        var result = deliveries.view("S-1", delivery);
        assertThat(result.state()).isEqualTo("REJECTED");
        assertThat(result.deliverySequence()).isPositive();
        assertThat(result.lastError().code()).isEqualTo("VALIDATION_ERROR");
        assertThat(result.rejectedPayload().path("items").size()).isEqualTo(2);
        assertThat(result.items()).isEmpty();
        assertThat(result.nextAttemptAt()).isNull();
        assertThat(eventCount()).isZero();
    }

    /**
     * П2. Component-Integration (PostgreSQL в контейнере). Проверяем поставку с нулевым количеством. Ноль должен
     * сохраниться в исходном JSON отказа, а в работу не должна уйти ни одна строка.
     */
    @Test
    void rejectedQuantityRemainsVisibleInOriginalPayload() {
        deliveries.receive(topic, 0, 1, "S-1", event(line("L-1", product, 0)));

        var result = deliveries.view("S-1", delivery);
        assertThat(result.state()).isEqualTo("REJECTED");
        assertThat(result.deliverySequence()).isPositive();
        assertThat(result.rejectedPayload().at("/items/0/quantity").intValue()).isZero();
        assertThat(result.rejectedPayload().at("/items/0/quantity").isIntegralNumber()).isTrue();
        assertThat(result.items()).isEmpty();
        assertThat(deliveries.claimPricing()).isEmpty();
        assertThat(eventCount()).isZero();
    }

    /**
     * П3. Component-Integration (PostgreSQL в контейнере). Дважды передаём повреждённый JSON по одним координатам.
     * Если убрать защиту от повторной вставки, появится вторая запись или ошибка уникальности.
     */
    @Test
    void recordsBrokenEnvelopeOnce() {
        deliveries.receive(topic, 0, 5, "S-1", "{");
        deliveries.receive(topic, 0, 5, "S-1", "{");

        assertThat(jdbc.queryForList("""
                SELECT raw_message FROM delivery_diagnostics
                WHERE topic=? AND partition_id=0 AND kafka_offset=5 AND code='VALIDATION_ERROR'
                """, String.class, topic)).containsExactly("{");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM delivery_diagnostics WHERE topic=?", Integer.class, topic))
                .isOne();
    }

    /**
     * П3. Component-Integration (PostgreSQL в контейнере). Есть только S-1 и S-2. Для S-404 ключ совпадает с телом,
     * но запрос к справочнику должен привести к диагностике NOT_FOUND без новой поставки.
     */
    @Test
    void rejectsStoreOutsideDirectory() {
        String raw = event(first).replace("S-1", "S-404");
        deliveries.receive(topic, 0, 5, "S-404", raw);

        assertThat(jdbc.queryForList("SELECT code FROM delivery_diagnostics WHERE topic=? AND partition_id=0 AND kafka_offset=5",
                String.class, topic)).containsExactly("NOT_FOUND");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM deliveries WHERE delivery_id=?", Integer.class, delivery)).isZero();
    }

    /**
     * Ц3. Component-Integration (PostgreSQL в контейнере). Проверяем цены после сбоя второй строки. Если расчёт
     * продолжится с неё, первая останется по 120 ₽. После повтора обе должны стоить 130 ₽.
     */
    @Test
    void repricesAllLinesAfterSecondQuoteFails() {
        deliveries.receive(topic, 0, 1, "S-1", event(first, line("L-2", UUID.randomUUID().toString(), 2)));
        var initial = deliveries.view("S-1", delivery);
        var a = initial.items().getFirst();
        var b = initial.items().getLast();
        var client = mock(TariffClient.class);
        when(client.price(a, "MOSCOW")).thenReturn(priced(a, "0.200000", "120.00", 1), priced(a, "0.300000", "130.00", 2));
        when(client.price(b, "MOSCOW")).thenThrow(new DeliveryException(503, "DEPENDENCY_UNAVAILABLE", "Нет связи"))
                .thenReturn(priced(b, "0.300000", "130.00", 2));
        var worker = new DeliveryPricingService(deliveries, client);

        worker.priceOne();

        var waiting = deliveries.view("S-1", delivery);
        assertThat(waiting.state()).isEqualTo("WAITING_PRICING");
        assertThat(waiting.nextAttemptAt()).isAfter(clock.instant());
        assertThat(waiting.lastError().code()).isEqualTo("DEPENDENCY_UNAVAILABLE");
        assertThat(waiting.items()).containsExactly(a, b);
        assertThat(eventCount()).isZero();

        deliveries.retry("S-1", delivery);
        worker.priceOne();

        var posted = deliveries.view("S-1", delivery);
        assertThat(posted.state()).isEqualTo("POSTED");
        assertThat(posted.attemptCount()).isEqualTo(2);
        assertThat(posted.deliverySequence()).isEqualTo(initial.deliverySequence());
        assertThat(posted.receivedAt()).isEqualTo(initial.receivedAt());
        assertThat(posted.items()).extracting(Line::salePrice).containsExactly("130.00", "130.00");
        assertThat(posted.items()).extracting(Line::tariffVersion).containsExactly(2L, 2L);
        assertThat(eventCount()).isOne();
        verify(client, times(2)).price(a, "MOSCOW");
    }

    /**
     * Ц4. Component-Integration (PostgreSQL в контейнере). Запрашиваем повтор во время расчёта. Второй обработчик
     * не должен получить работу, а повторная запись по 130 ₽ не должна заменить проведённые 120 ₽.
     */
    @Test
    void manualRetryDoesNotStealPricing() {
        deliveries.receive(topic, 0, 1, "S-1", event(first));
        var active = deliveries.claimPricing().orElseThrow();
        deliveries.retry("S-1", delivery);
        assertThat(deliveries.claimPricing()).isEmpty();

        var lines = List.of(priced(active.items().getFirst(), "0.200000", "120.00", 1));
        assertThat(deliveries.post(active, lines)).isTrue();
        var posted = deliveries.view("S-1", delivery);
        var replacement = priced(active.items().getFirst(), "0.300000", "130.00", 2);
        assertThat(deliveries.post(active, List.of(replacement))).isFalse();
        assertThat(deliveries.view("S-1", delivery)).isEqualTo(posted);
        assertThat(deliveries.view("S-1", delivery).state()).isEqualTo("POSTED");
        assertThat(eventCount()).isOne();
    }

    /**
     * С1. Component-Integration (PostgreSQL в контейнере). После ошибки снова читаем очередь. Должны получить
     * прежние eventId и JSON во второй попытке. Нового расчёта и второго события быть не должно.
     */
    @Test
    void retriesStoredGoodsEventWithoutRepricing() {
        deliveries.receive(topic, 0, 1, "S-1", event(first));
        var work = deliveries.claimPricing().orElseThrow();
        deliveries.post(work, List.of(priced(work.items().getFirst(), "0.200000", "120.00", 1)));
        var original = deliveries.claimOutbox().orElseThrow();

        deliveries.failedSend(original);
        assertThat(deliveries.claimOutbox()).isEmpty();
        jdbc.update("UPDATE warehouse_outbox SET next_attempt_at=? WHERE event_id=?",
                java.sql.Timestamp.from(clock.instant()), original.eventId());
        var retry = deliveries.claimOutbox().orElseThrow();
        assertThat(retry.eventId()).isEqualTo(original.eventId());
        assertThat(retry.payload()).isEqualTo(original.payload());
        assertThat(retry.attemptCount()).isEqualTo(2);
        assertThat(deliveries.claimPricing()).isEmpty();
        assertThat(eventCount()).isOne();
    }

    /** @return число зафиксированных исходящих событий только для текущей поставки */
    private int eventCount() {
        return jdbc.queryForObject("SELECT count(*) FROM warehouse_outbox WHERE store_id='S-1' AND delivery_id=?",
                Integer.class, delivery);
    }

    /**
     * Строит JSON входной строки с закупкой по 100 ₽ для проверки приёмки.
     * @param id уникальный номер строки в поставке
     * @param uuid код товара в исходном регистре
     * @param quantity количество единиц
     * @return строка без данных расчёта
     */
    private String line(String id, String uuid, int quantity) {
        return """
                {"lineId":"%s","productId":"%s","productType":"%s","shortName":"Мыло",
                 "description":"","quantity":%d,"purchasePrice":"100.00","currency":"RUB"}
                """.formatted(id, uuid, ProductType.NON_FOOD, quantity);
    }

    /**
     * Создаёт отдельное входное событие для одной и той же поставки теста.
     * @param items строки в исходном порядке
     * @return конверт с новым идентификатором события
     */
    private String event(String... items) {
        return """
                {"eventId":"%s","eventType":"DeliveryReceived","schemaVersion":1,"occurredAt":"2026-10-09T12:00:00Z",
                 "storeId":"S-1","payload":{"deliveryId":"%s","items":[%s]}}
                """.formatted(UUID.randomUUID(), delivery, String.join(",", items));
    }

    /**
     * Подготавливает ответ клиента, чтобы проверить работу с результатом расчёта без сети.
     * @param input исходная строка
     * @param rate наценка в виде доли
     * @param price ожидаемая цена продажи
     * @param version версия правила
     * @return строка с заполненными данными тарифа
     */
    private Line priced(Line input, String rate, String price, long version) {
        return new Line(input.lineId(), input.productId(), input.productType(), input.shortName(), input.description(),
                input.quantity(), input.purchasePrice(), input.currency(), rate, UUID.randomUUID(), version, price);
    }
}
