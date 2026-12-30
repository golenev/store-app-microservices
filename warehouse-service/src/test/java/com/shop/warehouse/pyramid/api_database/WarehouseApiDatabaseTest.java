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
 * Проверяет запросы API поставок и сохранённые строки в отдельном PostgreSQL в контейнере. MockMvc
 * выполняет контроллеры и обработку ошибок без сетевого HTTP-сервера. Миграции сервиса создают схему;
 * подготовка данных и операции сервиса завершают свои транзакции до независимого чтения результата. Kafka
 * и базы Docker Compose не используются.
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
     * WH-API-DB-001. При подготовленной ожидающей поставке запрашивает её через GET. Проверяет магазин, даты,
     * состояние и денежные значения строки.
     * Component-Integration (PostgreSQL в контейнере). Отдельно записываем поставку и 10 единиц по 100 ₽. Если GET
     * потеряет строку товара, одного верного статуса будет мало.
     */
    @Test @DisplayName("WH-API-DB-001: подготовленная поставка читается со всеми исходными полями")
    void readsPreparedDelivery() throws Exception {
        View view=read(mvc.perform(get(path())).andExpect(status().isOk()).andReturn());
        assertThat(view.storeId()).isEqualTo(storeId); assertThat(view.deliveryId()).isEqualTo(deliveryId);
        assertThat(view.deliverySequence()).isEqualTo(deliverySequence); assertThat(view.state()).isEqualTo("WAITING_PRICING");
        assertThat(view.receivedAt()).isEqualTo(RECEIVED); assertThat(view.postedAt()).isNull(); assertThat(view.attemptCount()).isZero();
        assertThat(view.nextAttemptAt()).isEqualTo(clock.instant().plusSeconds(3600)); assertThat(view.lastError()).isNull();
        assertThat(view.items()).containsExactly(new Line("L-1",productId,ProductType.NON_FOOD,"Мыло","Описание",10,"100.00","RUB",null,null,null,null));
    }

    /**
     * WH-API-DB-002. Для ожидающей поставки отправляет POST повтора расчёта. Проверяет, что время следующей
     * попытки стало равно фиксированному текущему времени, а состояние и число попыток не изменились.
     * Component-Integration (PostgreSQL в контейнере). Ставим повтор на час позже. После ручного запроса читаем
     * время из БД. Если оно осталось прежним, расчёт сейчас не начнётся.
     */
    @Test @DisplayName("WH-API-DB-002: повтор расчёта фиксирует немедленную попытку в базе данных")
    void schedulesRetry() throws Exception {
        View view=read(mvc.perform(post(path()+"/retry-pricing")).andExpect(status().isAccepted()).andReturn());
        assertThat(nextAttempt()).isEqualTo(clock.instant()); assertThat(view.nextAttemptAt()).isEqualTo(clock.instant());
        assertThat(view.state()).isEqualTo("WAITING_PRICING"); assertThat(view.attemptCount()).isZero();
        assertThat(jdbc.queryForObject("SELECT attempt_count FROM deliveries WHERE store_id=? AND delivery_id=?",Long.class,storeId,deliveryId)).isZero();
    }

    /**
     * WH-API-DB-003. Запрашивает неизвестную поставку через GET. Проверяет {@code NOT_FOUND} и сохранение
     * прежнего числа строк своих поставок.
     * Component-Integration (PostgreSQL в контейнере). Ищем в таблице номера подготовленной и неизвестной поставок.
     * Если GET создал строку для D-missing, увидим два номера вместо одного.
     */
    @Test @DisplayName("WH-API-DB-003: чтение отсутствующей поставки не создаёт запись")
    void rejectsMissingRead() throws Exception {
        mvc.perform(get("/stores/"+storeId+"/deliveries/D-missing")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(jdbc.queryForList("SELECT delivery_id FROM deliveries WHERE store_id=? AND delivery_id IN (?, 'D-missing')",
                String.class, storeId, deliveryId)).containsExactly(deliveryId);
    }

    /**
     * WH-API-DB-004. Отправляет POST повтора расчёта неизвестной поставки. Проверяет {@code NOT_FOUND}: новая
     * поставка не создаётся.
     * Component-Integration (PostgreSQL в контейнере). После запроса повтора ищем D-missing в таблице. Проверяем,
     * что сервис не создал поставку под отсутствующим номером.
     */
    @Test @DisplayName("WH-API-DB-004: повтор отсутствующей поставки не создаёт запись")
    void rejectsMissingRetry() throws Exception {
        mvc.perform(post("/stores/"+storeId+"/deliveries/D-missing/retry-pricing")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(jdbc.queryForList("SELECT delivery_id FROM deliveries WHERE store_id=? AND delivery_id IN (?, 'D-missing')",
                String.class, storeId, deliveryId)).containsExactly(deliveryId);
        assertThat(nextAttempt()).isEqualTo(clock.instant().plusSeconds(3600));
    }

    /**
     * WH-API-DB-005. Через SQL переводит поставку в {@code POSTED}, затем запрашивает повтор расчёта.
     * Проверяет конфликт и сохранение состояния и даты поставки.
     * Component-Integration (PostgreSQL в контейнере). Уже есть проведённая поставка. После отказа проверяем, что
     * POSTED и время проведения сохранились, новой попытки нет.
     */
    @Test @DisplayName("WH-API-DB-005: повтор уже оприходованной поставки отклоняется без изменения")
    void rejectsPostedRetry() throws Exception {
        jdbc.update("UPDATE deliveries SET state='POSTED',posted_at=?,next_attempt_at=NULL WHERE store_id=? AND delivery_id=?",Timestamp.from(clock.instant()),storeId,deliveryId);
        mvc.perform(post(path()+"/retry-pricing")).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DELIVERY_NOT_WAITING_PRICING"));
        assertThat(jdbc.queryForObject("SELECT state FROM deliveries WHERE store_id=? AND delivery_id=?",String.class,storeId,deliveryId)).isEqualTo("POSTED");
        View view=read(mvc.perform(get(path())).andExpect(status().isOk()).andReturn());
        assertThat(view.postedAt()).isEqualTo(clock.instant()); assertThat(view.nextAttemptAt()).isNull();
    }

    /**
     * WH-API-DB-006. Через SQL назначает владельца расчёта и срок его работы. POST повтора меняет расписание,
     * сохраняя идентификатор владельца и его срок.
     * Component-Integration (PostgreSQL в контейнере). Назначаем владельца на 30 секунд. Если ручной повтор сотрёт
     * его токен или срок, второму обработчику достанется та же поставка.
     */
    @Test @DisplayName("WH-API-DB-006: повтор расчёта сохраняет действующую аренду попытки")
    void preservesLeaseOnRetry() throws Exception {
        UUID token=UUID.randomUUID(); Instant until=clock.instant().plusSeconds(30);
        jdbc.update("UPDATE deliveries SET lease_token=?,lease_until=? WHERE store_id=? AND delivery_id=?",token,Timestamp.from(until),storeId,deliveryId);
        mvc.perform(post(path()+"/retry-pricing")).andExpect(status().isAccepted());
        assertThat(jdbc.queryForObject("SELECT lease_token FROM deliveries WHERE store_id=? AND delivery_id=?",UUID.class,storeId,deliveryId)).isEqualTo(token);
        assertThat(jdbc.queryForObject("SELECT lease_until FROM deliveries WHERE store_id=? AND delivery_id=?",Timestamp.class,storeId,deliveryId).toInstant()).isEqualTo(until);
        assertThat(nextAttempt()).isEqualTo(clock.instant());
    }

    /**
     * WH-API-DB-007. Через SQL меняет количество с 10 на 3 и закупочную цену на 105.25. GET должен вернуть оба
     * новых значения.
     * Component-Integration (PostgreSQL в контейнере). Меняем 10 единиц по 100 ₽ на 3 по 105,25 ₽ в обход API. Так
     * видно, откуда GET взял количество и цену.
     */
    @Test @DisplayName("WH-API-DB-007: прямое изменение строки поставки видно при чтении")
    void readsDirectUpdate() throws Exception {
        jdbc.update("UPDATE delivery_items SET quantity=3,purchase_price=105.25 WHERE store_id=? AND delivery_id=?",storeId,deliveryId);
        View view=read(mvc.perform(get(path())).andExpect(status().isOk()).andReturn());
        assertThat(view.items()).containsExactly(new Line("L-1",productId,ProductType.NON_FOOD,"Мыло","Описание",3,"105.25","RUB",null,null,null,null));
    }

    /**
     * WH-API-DB-008. Удаляет строку и саму поставку через SQL. GET должен вернуть {@code NOT_FOUND}, а не
     * прежнее состояние.
     * Component-Integration (PostgreSQL в контейнере). Удаляем поставку и её товары в обход API. Ответ 200 вместо 404
     * покажет, что сервис отдал старые данные.
     */
    @Test @DisplayName("WH-API-DB-008: прямое удаление поставки делает её недоступной")
    void rejectsDirectDelete() throws Exception {
        jdbc.update("DELETE FROM delivery_items WHERE store_id=? AND delivery_id=?",storeId,deliveryId);
        jdbc.update("DELETE FROM deliveries WHERE store_id=? AND delivery_id=?",storeId,deliveryId);
        mvc.perform(get(path())).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    /**
     * WH-API-DB-009. Запрашивает существующую поставку через другой магазин и проверяет {@code NOT_FOUND}.
     * Затем убеждается, что она доступна через свой магазин.
     * Component-Integration (PostgreSQL в контейнере). Есть поставка S-1. Запрос без фильтра магазина вернул бы её
     * и для S-2. Ждём 404 в S-2 и успешное чтение в S-1.
     */
    @Test @DisplayName("WH-API-DB-009: поставка чужого магазина не раскрывается")
    void rejectsOtherStore() throws Exception {
        mvc.perform(get("/stores/S-2/deliveries/"+deliveryId)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(read(mvc.perform(get(path())).andExpect(status().isOk()).andReturn()).storeId()).isEqualTo(storeId);
    }

    /**
     * При подготовке вырос номер приёмки S-1. Попытка сменить город S-2 должна отклоняться
     * независимо от поставок. Проверяет обе привязки после отката транзакции.
     * Component-Integration (PostgreSQL в контейнере). Увеличиваем счётчик S-1 и пробуем сменить город S-2. Триггер
     * должен запретить только смену города.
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
