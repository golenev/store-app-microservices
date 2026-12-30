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

/**
 * Передаём сообщение прямо обработчику склада и читаем из PostgreSQL, что сохранилось после приёмки, расчёта
 * цены и повторной отправки. Kafka в этих тестах не участвует.
 */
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
     * П1. Component-Integration (PostgreSQL в контейнере). Склад получил одну поставку дважды. Проверяем в
     * PostgreSQL, что вторая транзакция ждёт первую. После обеих попыток у поставки должен остаться один
     * номер, в ней три единицы товара, а в очереди одно сообщение. Если запускать обработчики по очереди,
     * можно пропустить двойную приёмку.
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
     * П1. Component-Integration (PostgreSQL в контейнере). Сначала поставщик указал три единицы, затем семь
     * под тем же номером поставки. Заново читаем поставку и журнал ошибок. В журнале ждём
     * DELIVERY_CONTENT_CONFLICT, в поставке по-прежнему три единицы. Сравнение двух сообщений не покажет, если
     * склад успел заменить количество до отказа.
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
     * П2. Component-Integration (PostgreSQL в контейнере). В двух строках один UUID с разным регистром букв. В
     * базе ждём REJECTED и обе исходные строки для разбора ошибки. Принятых строк и сообщений для магазина
     * быть не должно. По отказу декодера нельзя узнать, сохранил ли склад первую строку как принятую.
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
     * П2. Component-Integration (PostgreSQL в контейнере). Поставщик указал ноль единиц. Передаём событие
     * обработчику и читаем отказ из базы. У поставки должны сохраниться номер и исходный ноль. Проверяем, что
     * запрос на расчёт цен её не выберет. Отдельная проверка количества не выявит ошибку отбора поставок по
     * статусу.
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
     * П3. Component-Integration (PostgreSQL в контейнере). Дважды передаём складу оборванный JSON из одной
     * позиции Kafka. В журнале ищем исходный текст по топику, разделу и смещению. Проверка двух вызовов
     * репозитория не покажет, создал ли повтор вторую запись об одной ошибке. В базе должна остаться одна.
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
     * П3. Component-Integration (PostgreSQL в контейнере). В ключе и в тексте сообщения указан S-404.
     * Сравнение этих значений пройдёт, хотя в базе есть только S-1 и S-2. Проверяем, что склад сверился со
     * справочником, сохранил ошибку NOT_FOUND и не создал поставку для неизвестного магазина.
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
     * Ц3. Component-Integration (PostgreSQL в контейнере). Склад рассчитал 120 ₽ для первого товара, а на
     * втором потерял связь с сервисом тарифов. В базе обе цены продажи пока пусты. Меняем ставку и повторяем
     * расчёт. Ждём две цены по 130 ₽ и одно сообщение. По вызову повтора не узнать, сохранилась ли у первого
     * товара старая цена 120 ₽.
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
     * Ц4. Component-Integration (PostgreSQL в контейнере). Во время расчёта сотрудник просит повторить его.
     * Проверяем, что база не выдаёт занятую поставку ещё раз. После проведения по 120 ₽ пробуем записать 130
     * ₽. В базе должны остаться 120 ₽ и одно сообщение. Заглушка с готовым отказом скроет ошибку в SQL,
     * которая позволит переписать проведённую поставку.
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
     * С1. Component-Integration (PostgreSQL в контейнере). Имитируем сбой отправки сообщения о приходе. В базе
     * переносим время повтора на текущий момент и снова читаем очередь. Ждём прежний номер и текст сообщения
     * без нового расчёта. По вызову отправителя не узнать, создал ли склад ещё одну запись вместо повтора.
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
