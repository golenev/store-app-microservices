package com.shop.warehouse.pyramid.api_database;

import com.shop.warehouse.model.ProductType;
import com.shop.warehouse.dto.Line;
import com.shop.warehouse.dto.View;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.WebApplicationContext;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Проверяем, что склад показывает по номеру поставки и как назначает повторный расчёт. MockMvc вызывает
 * контроллеры без сетевого порта. Миграции склада создают таблицы в отдельном контейнере PostgreSQL.
 * Результат читаем после завершения транзакции. Kafka и базы стенда не используем.
 */
@Tag("component-integration")
@ResourceLock("warehouse-pricing-queue")
@WebAppConfiguration
@SpringJUnitConfig(WarehouseApiDatabaseConfig.class)
class WarehouseApiDatabaseTest {
    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private ObjectMapper mapper;
    @Autowired private Clock clock;
    private MockMvc mvc;
    private final String storeId = "S-1";
    private String deliveryId;
    private final String productId = UUID.randomUUID().toString();
    private long deliverySequence;
    private static final Instant RECEIVED = Instant.parse("2026-10-09T11:00:00Z");
    /**
     * В существующем S-1 получает очередной номер приёмки и создаёт одну ожидающую расчёта
     * поставку с уникальным идентификатором. Справочник магазинов создаёт Flyway.
     */
    @BeforeEach void prepare() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        deliveryId = "D-" + UUID.randomUUID();
        deliverySequence = jdbc.queryForObject("""
                UPDATE stores SET delivery_sequence = delivery_sequence + 1
                WHERE store_id = ? RETURNING delivery_sequence
                """, Long.class, storeId);
        jdbc.update("""
                INSERT INTO deliveries(store_id,delivery_id,delivery_sequence,fingerprint,state,received_at,next_attempt_at,original_payload)
                VALUES(?,?,?,?,'WAITING_PRICING',?,?,?::jsonb)
                """, storeId, deliveryId, deliverySequence, "b".repeat(64),
                Timestamp.from(RECEIVED), Timestamp.from(clock.instant().plusSeconds(3600)), "{}");
        jdbc.update("""
                INSERT INTO delivery_items(store_id,delivery_id,line_id,product_id,product_type,short_name,
                                           description,quantity,purchase_price,currency)
                VALUES(?,?,'L-1',?,?,'Мыло','Описание',10,100.00,'RUB')
                """, storeId, deliveryId, productId, ProductType.NON_FOOD.name());
    }
    /**
     * Удаляет только свою поставку и связанные с ней строки. Оба магазина и счётчик
     * первой приёмки сохраняются для следующих сценариев.
     */
    @AfterEach void cleanup() {
        for (String table : List.of("warehouse_outbox", "received_events", "delivery_items", "deliveries")) {
            jdbc.update("DELETE FROM " + table + " WHERE store_id=? AND delivery_id=?", storeId, deliveryId);
        }
    }

    /**
     * WH-API-DB-001. Component-Integration (PostgreSQL в контейнере). Цена продажи ещё не рассчитана.
     * Записываем поставку и строку с десятью единицами по 100 ₽ в разные таблицы. В ответе API сверяем товар,
     * количество, закупочную цену и время следующей попытки. Так заметим потерю строки при чтении.
     */
    @Test @DisplayName("WH-API-DB-001: Пока склад ждёт расчёта, в поставке видны количество и закупочная цена")
    void readsPreparedDelivery() throws Exception {
        View view=read(mvc.perform(get(path())).andExpect(status().isOk()).andReturn());
        assertThat(view.storeId()).isEqualTo(storeId); assertThat(view.deliveryId()).isEqualTo(deliveryId);
        assertThat(view.deliverySequence()).isEqualTo(deliverySequence); assertThat(view.state()).isEqualTo("WAITING_PRICING");
        assertThat(view.receivedAt()).isEqualTo(RECEIVED); assertThat(view.postedAt()).isNull(); assertThat(view.attemptCount()).isZero();
        assertThat(view.nextAttemptAt()).isEqualTo(clock.instant().plusSeconds(3600)); assertThat(view.lastError()).isNull();
        assertThat(view.items()).containsExactly(new Line("L-1",productId,ProductType.NON_FOOD,"Мыло","Описание",10,"100.00","RUB",null,null,null,null));
    }

    /**
     * WH-API-DB-002. Component-Integration (PostgreSQL в контейнере). Расчёт назначен через час. Сотрудник
     * просит повторить его сейчас. Сверяем время в ответе и в базе. Новая попытка уже разрешена, но счётчик ещё
     * не вырос, а поставка по-прежнему ждёт расчёта.
     */
    @Test @DisplayName("WH-API-DB-002: После ручного запроса склад может повторить расчёт сразу")
    void schedulesRetry() throws Exception {
        View view=read(mvc.perform(post(path()+"/retry-pricing")).andExpect(status().isAccepted()).andReturn());
        assertThat(nextAttempt()).isEqualTo(clock.instant()); assertThat(view.nextAttemptAt()).isEqualTo(clock.instant());
        assertThat(view.state()).isEqualTo("WAITING_PRICING"); assertThat(view.attemptCount()).isZero();
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM deliveries WHERE store_id=? AND delivery_id=?",Long.class,storeId,deliveryId)).isZero();
    }

    /**
     * WH-API-DB-003. Component-Integration (PostgreSQL в контейнере). По номеру D-missing склад должен вернуть
     * 404. Ищем в таблице этот номер и номер существующей поставки. Если при чтении склад создал лишнюю запись,
     * увидим две поставки вместо одной.
     */
    @Test @DisplayName("WH-API-DB-003: Запрос по неизвестному номеру не создаёт поставку")
    void rejectsMissingRead() throws Exception {
        mvc.perform(get("/stores/"+storeId+"/deliveries/D-missing")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(jdbc.queryForList("SELECT delivery_id FROM deliveries WHERE store_id=? AND delivery_id IN (?, 'D-missing')",
                String.class, storeId, deliveryId)).containsExactly(deliveryId);
    }

    /**
     * WH-API-DB-004. Component-Integration (PostgreSQL в контейнере). Сотрудник запросил повторный расчёт по
     * номеру D-missing. Ждём 404 и проверяем, что в таблице осталась только исходная поставка. Запрос повтора
     * не должен создавать новую.
     */
    @Test @DisplayName("WH-API-DB-004: Склад не создаёт поставку по запросу повторного расчёта")
    void rejectsMissingRetry() throws Exception {
        mvc.perform(post("/stores/"+storeId+"/deliveries/D-missing/retry-pricing")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(jdbc.queryForList("SELECT delivery_id FROM deliveries WHERE store_id=? AND delivery_id IN (?, 'D-missing')",
                String.class, storeId, deliveryId)).containsExactly(deliveryId);
        assertThat(nextAttempt()).isEqualTo(clock.instant().plusSeconds(3600));
    }

    /**
     * WH-API-DB-005. Component-Integration (PostgreSQL в контейнере). Склад уже рассчитал цену и провёл
     * поставку. На запрос повторного расчёта ждём 409. В базе должен остаться статус POSTED, а в ответе при
     * чтении прежнее время проведения без новой попытки.
     */
    @Test @DisplayName("WH-API-DB-005: Уже проведённую поставку нельзя оценить повторно")
    void rejectsPostedRetry() throws Exception {
        jdbc.update("UPDATE deliveries SET state='POSTED',posted_at=?,next_attempt_at=NULL WHERE store_id=? AND delivery_id=?",Timestamp.from(clock.instant()),storeId,deliveryId);
        mvc.perform(post(path()+"/retry-pricing")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DELIVERY_NOT_WAITING_PRICING"));
        assertThat(jdbc.queryForObject("SELECT state FROM deliveries WHERE store_id=? AND delivery_id=?",String.class,storeId,deliveryId)).isEqualTo("POSTED");
        View view=read(mvc.perform(get(path())).andExpect(status().isOk()).andReturn());
        assertThat(view.postedAt()).isEqualTo(clock.instant()); assertThat(view.nextAttemptAt()).isNull();
    }

    /**
     * WH-API-DB-006. Component-Integration (PostgreSQL в контейнере). Обработчик получил 30 секунд на расчёт. В
     * это время сотрудник запросил повтор. Проверяем, что в таблице изменилось время следующей попытки, а токен
     * и срок работы первого обработчика сохранились. Иначе одну поставку могут провести дважды.
     */
    @Test @DisplayName("WH-API-DB-006: Ручной повтор оставляет расчёт за первым обработчиком")
    void preservesLeaseOnRetry() throws Exception {
        UUID token=UUID.randomUUID(); Instant until=clock.instant().plusSeconds(30);
        jdbc.update("UPDATE deliveries SET lease_token=?,lease_until=? WHERE store_id=? AND delivery_id=?",token,Timestamp.from(until),storeId,deliveryId);
        mvc.perform(post(path()+"/retry-pricing")).andExpect(status().isAccepted());
        assertThat(jdbc.queryForObject("SELECT lease_token FROM deliveries WHERE store_id=? AND delivery_id=?",UUID.class,storeId,deliveryId)).isEqualTo(token);
        assertThat(jdbc.queryForObject("SELECT lease_until FROM deliveries WHERE store_id=? AND delivery_id=?",Timestamp.class,storeId,deliveryId).toInstant()).isEqualTo(until);
        assertThat(nextAttempt()).isEqualTo(clock.instant());
    }

    /**
     * WH-API-DB-007. Component-Integration (PostgreSQL в контейнере). В строке поставки было десять единиц по
     * 100 ₽. Прямо в базе меняем их на три по 105,25 ₽. При чтении поставки через API должны измениться и
     * количество, и закупочная цена.
     */
    @Test @DisplayName("WH-API-DB-007: После изменения в базе склад возвращает три единицы по 105,25 ₽")
    void readsDirectUpdate() throws Exception {
        jdbc.update("UPDATE delivery_items SET quantity=3,purchase_price=105.25 WHERE store_id=? AND delivery_id=?",storeId,deliveryId);
        View view=read(mvc.perform(get(path())).andExpect(status().isOk()).andReturn());
        assertThat(view.items()).containsExactly(new Line("L-1",productId,ProductType.NON_FOOD,"Мыло","Описание",3,"105.25","RUB",null,null,null,null));
    }

    /**
     * WH-API-DB-008. Component-Integration (PostgreSQL в контейнере). Удаляем поставку вместе с товарами
     * напрямую из базы. При следующем запросе по её номеру ждём 404. Если склад продолжает выдавать сохранённую
     * копию, он вернёт старую поставку.
     */
    @Test @DisplayName("WH-API-DB-008: При запросе удалённой поставки склад возвращает 404")
    void rejectsDirectDelete() throws Exception {
        jdbc.update("DELETE FROM delivery_items WHERE store_id=? AND delivery_id=?",storeId,deliveryId);
        jdbc.update("DELETE FROM deliveries WHERE store_id=? AND delivery_id=?",storeId,deliveryId);
        mvc.perform(get(path())).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    /**
     * WH-API-DB-009. Component-Integration (PostgreSQL в контейнере). Поставка адресована Москве. Запрашиваем
     * её сначала для Петербурга, затем для Москвы. Если в SQL пропущен код магазина, оба запроса вернут
     * поставку. Ждём 404 в первом случае и данные поставки во втором.
     */
    @Test @DisplayName("WH-API-DB-009: Московская поставка доступна только московскому магазину")
    void rejectsOtherStore() throws Exception {
        mvc.perform(get("/stores/S-2/deliveries/"+deliveryId)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(read(mvc.perform(get(path())).andExpect(status().isOk()).andReturn()).storeId()).isEqualTo(storeId);
    }

    /**
     * Component-Integration (PostgreSQL в контейнере). При приёмке склад увеличивает счётчик поставок Москвы.
     * Затем пробуем изменить город петербургского магазина. Проверяем, что триггер базы запрещает смену города
     * и при этом позволяет нумеровать поставки.
     */
    @Test
    void protectsCitiesWhileAllowingDeliverySequence() {
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            jdbc.update("UPDATE stores SET city='MOSCOW' WHERE store_id='S-2'");
        })).rootCause().isInstanceOfSatisfying(java.sql.SQLException.class,
                error -> assertThat(error.getSQLState()).isEqualTo("23514"));
        assertThat(jdbc.queryForList("SELECT store_id || '=' || city FROM stores ORDER BY store_id", String.class))
                .containsExactly("S-1=MOSCOW", "S-2=SPB");
    }

    /**
     * Возвращает адрес API чтения собственной поставки теста.
     *
     * @return адрес API собственной поставки
     */
    private String path() { return "/stores/"+storeId+"/deliveries/"+deliveryId; }
    /**
     * Читает JSON-ответ в модель состояния поставки. Проверки полей выполняет сам сценарий.
     *
     * @param result результат обработки запроса MockMvc с JSON-телом ответа
     * @return состояние поставки с датами, попытками и строками
     */
    private View read(MvcResult result) throws Exception { return mapper.readValue(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8),View.class); }
    /**
     * Читает сохранённое время следующего расчёта напрямую из PostgreSQL после завершения операции сервиса.
     *
     * @return момент времени; для отсутствующей даты в БД {@code null}
     */
    private Instant nextAttempt() { return jdbc.queryForObject("SELECT next_attempt_at FROM deliveries WHERE store_id=? AND delivery_id=?",Timestamp.class,storeId,deliveryId).toInstant(); }

}
