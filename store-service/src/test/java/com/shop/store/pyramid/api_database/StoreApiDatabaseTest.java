package com.shop.store.pyramid.api_database;

import com.shop.store.dto.Cart;
import com.shop.store.dto.CartLine;
import com.shop.store.dto.Catalog;
import com.shop.store.dto.PutItem;
import com.shop.store.dto.Stock;
import com.shop.store.dto.StoreOption;
import com.shop.store.dto.UiSettings;
import com.shop.store.dto.Submission;
import com.shop.store.dto.SubmitInput;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import com.shop.store.entity.*;
import com.shop.store.repository.jpa.*;
import com.shop.store.service.GoodsReceiptService;
import com.shop.store.service.CartService;
import com.shop.store.service.SubmissionService;
import com.shop.store.service.SubmissionTransactionService;
import com.shop.store.codec.ShopCodec;
import com.shop.store.model.OutboxWork;
import com.shop.store.model.ProductType;
import com.shop.store.repository.SubmissionRepository;
import com.shop.store.entity.IncomingDiagnosticId;
import com.shop.store.exception.ShopException;
import com.shop.store.messaging.dto.GoodsEvent;
import com.shop.store.messaging.dto.PostedLine;
import com.shop.store.messaging.dto.PostedPayload;
import java.sql.Timestamp;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.math.BigDecimal;
import java.util.function.Supplier;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Проверяет запросы API магазина и сохранённые строки в отдельном PostgreSQL в контейнере. MockMvc
 * выполняет контроллеры и обработку ошибок без сетевого HTTP-сервера. Flyway создаёт схему, Hibernate проверяет её;
 * подготовка данных и операции сервиса завершают свои транзакции до независимого чтения результата. Kafka
 * и базы Docker Compose не используются.
 */
@Tag("component-integration")
@Execution(ExecutionMode.SAME_THREAD)
@Testcontainers
@WebAppConfiguration
@SpringJUnitConfig(StoreApiDatabaseConfig.class)
class StoreApiDatabaseTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    @Autowired private WebApplicationContext context;
    @PersistenceContext private EntityManager entities;
    @Autowired private PlatformTransactionManager transactions;
    @Autowired private StoreScopeJpaRepository stores;
    @Autowired private ReceiptJpaRepository receipts;
    @Autowired private InventoryJpaRepository stocks;
    @Autowired private CartJpaRepository carts;
    @Autowired private CartItemJpaRepository items;
    @Autowired private GoodsReceiptService goods;
    @Autowired private CartService cartService;
    @Autowired private SubmissionService submissions;
    @Autowired private SubmissionTransactionService submissionTransactions;
    @Autowired private ShopCodec codec;
    @Autowired private SubmissionRepository submissionRepository;
    @Autowired private OutboxJpaRepository outbox;
    @Autowired private ObjectMapper mapper;
    @Autowired private Clock clock;
    private MockMvc mvc;
    private final String storeId = "S-1";
    private final String productId = UUID.randomUUID().toString();
    private UUID cartId;
    private UUID stockId;
    /**
     * В существующем московском магазине создаёт поставку и остаток 10 единиц по 120.00 через JPA.
     * Сценарии выполняются по очереди в отдельной БД класса. Конкурентные операции внутри теста
     * по-прежнему используют разные транзакции.
     * Первый UUID остатка начинается с 1, чтобы при сортировке в PostgreSQL он шёл раньше второго товара в О2.
     */
    @BeforeEach void prepare() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        cartId = UUID.randomUUID();
        stockId = UUID.fromString("1" + UUID.randomUUID().toString().substring(1));
        writeDb(() -> {
            receipts.saveAndFlush(ReceiptEntity.builder().storeId(storeId).deliveryId("D-1").deliverySequence(1)
                    .fingerprint("a".repeat(64)).receivedAt(clock.instant()).postedAt(clock.instant())
                    .appliedAt(clock.instant()).payload("{}").build());
            stocks.saveAndFlush(InventoryEntity.builder().stockItemId(stockId).storeId(storeId).productId(productId)
                    .productType(ProductType.NON_FOOD).shortName("Мыло").description("Описание").unitPrice(new BigDecimal("120.00"))
                    .currency("RUB").availableQuantity(10).lastDeliverySequence(1).build());
        });
    }
    /**
     * После сценария удаляет изменяемые данные S-1 из контейнера класса в порядке зависимостей.
     * Оба магазина, созданные миграцией, сохраняются.
     */
    @AfterEach void cleanup() {
        clearStoreData(storeId);
    }

    /**
     * Удаляет данные сценария в отдельной транзакции только из контейнера класса.
     * @param store код магазина, использованного сценарием. Справочник магазинов сохраняется
     */
    private void clearStoreData(String store) {
        writeDb(() -> {
            entities.createQuery("delete from IncomingDiagnosticEntity d where d.topic in :topics")
                    .setParameter("topics", List.of("invalid-" + store, "goods-" + store)).executeUpdate();
            for (String entity : List.of("OutboxEntity", "StockExpenseEntity", "SubmissionEntity", "CartItemEntity",
                    "CartEntity", "StockMovementEntity", "InventoryEntity", "ProcessedEventEntity", "ReceiptEntity")) {
                entities.createQuery("delete from " + entity + " e where e.storeId = :store")
                        .setParameter("store", store).executeUpdate();
            }
        });
    }

    /**
     * STORE-API-DB-001. При подготовленном остатке отправляет POST создания корзины. Проверяет, что сохранена
     * одна пустая открытая корзина; её поля совпадают в ответе, SQL и последующем GET.
     * Component-Integration (PostgreSQL в контейнере). Читаем корзину после POST. Если сервис только выдал UUID,
     * следующая транзакция не найдёт этой корзины.
     */
    @Test @DisplayName("STORE-API-DB-001: созданная корзина сохраняется открытой с версией 0")
    void createsCart() throws Exception {
        var response = mvc.perform(post("/stores/" + storeId + "/carts")).andExpect(status().isCreated()).andReturn();
        Cart created = read(response, Cart.class);
        assertThat(created.storeId()).isEqualTo(storeId);
        assertThat(created.version()).isZero(); assertThat(created.state()).isEqualTo("OPEN");
        assertThat(created.items()).isEmpty(); assertThat(created.totalAmount()).isEqualTo("0.00");
        assertThat(response.getResponse().getHeader("Location")).isEqualTo("/stores/" + storeId + "/carts/" + created.cartId());
        assertThat(readDb(() -> carts.findByStoreIdAndCartId(storeId, created.cartId()).orElseThrow().getVersion())).isZero();
        assertThat(readDb(() -> carts.findByStoreIdAndCartId(storeId, created.cartId()).orElseThrow().getState())).isEqualTo("OPEN");
        assertThat(read(mvc.perform(get("/stores/"+storeId+"/carts/"+created.cartId())).andExpect(status().isOk()).andReturn(), Cart.class)).isEqualTo(created);
    }

    /**
     * STORE-API-DB-002. Через JPA создаёт корзину с двумя единицами товара по 120.00 рублей. Запрашивает её
     * через GET и проверяет поля позиции и сумму 240.00 рублей.
     * Component-Integration (PostgreSQL в контейнере). Записываем две единицы по 120 ₽ в обход API. Если запрос
     * потеряет строку корзины при соединении с остатками, GET не вернёт 240 ₽.
     */
    @Test @DisplayName("STORE-API-DB-002: корзина из JPA читается с позицией и точной суммой")
    void readsPreparedCart() throws Exception {
        insertCart(); insertLine(2);
        Cart cart = read(mvc.perform(get(cartPath())).andExpect(status().isOk()).andReturn(), Cart.class);
        assertThat(cart.storeId()).isEqualTo(storeId); assertThat(cart.cartId()).isEqualTo(cartId);
        assertThat(cart.version()).isZero(); assertThat(cart.state()).isEqualTo("OPEN");
        assertThat(cart.items()).containsExactly(new CartLine(stockId,productId,"Мыло",2,"120.00","240.00"));
        assertThat(cart.totalAmount()).isEqualTo("240.00"); assertThat(cart.currency()).isEqualTo("RUB"); assertThat(cart.submissionId()).isNull();
    }

    /**
     * STORE-API-DB-003. Для корзины версии 0 отправляет PUT с количеством 3. Проверяет ответ и БД: в корзине
     * три единицы, версия стала 1, доступный остаток остался 10.
     * Component-Integration (PostgreSQL в контейнере). Читаем количество, версию и остаток отдельно от ответа PUT.
     * Увидим лишнее списание, если в наличии осталось 7 вместо 10.
     */
    @Test @DisplayName("STORE-API-DB-003: изменение количества позиции фиксируется без резервирования остатка")
    void updatesLine() throws Exception {
        insertCart();
        Cart cart = read(mvc.perform(put(cartPath()+"/items/"+stockId).contentType("application/json").content(mapper.writeValueAsString(new PutItem(3,0)))).andExpect(status().isOk()).andReturn(),Cart.class);
        assertThat(cart.version()).isEqualTo(1); assertThat(cart.totalAmount()).isEqualTo("360.00");
        assertThat(readDb(() -> items.findById(new CartItemId(cartId, stockId)).orElseThrow().getQuantity())).isEqualTo(3);
        assertThat(cartVersion()).isEqualTo(1); assertThat(stockQuantity()).isEqualTo(10);
    }

    /**
     * STORE-API-DB-004. Для корзины с подготовленной позицией отправляет DELETE. Проверяет пустой состав
     * ответа, удаление строки из БД и сохранение прежнего остатка товара.
     * Component-Integration (PostgreSQL в контейнере). Считаем строки после DELETE. Пустая корзина в ответе может
     * скрыть оставшуюся в таблице позицию.
     */
    @Test @DisplayName("STORE-API-DB-004: удаление позиции фиксируется с однократным увеличением версии")
    void deletesLine() throws Exception {
        insertCart(); insertLine(2);
        Cart cart = read(mvc.perform(delete(cartPath()+"/items/"+stockId).param("expectedCartVersion","0")).andExpect(status().isOk()).andReturn(),Cart.class);
        assertThat(cart.items()).isEmpty(); assertThat(cart.version()).isEqualTo(1); assertThat(cart.totalAmount()).isEqualTo("0.00");
        assertThat(lineCount()).isZero(); assertThat(cartVersion()).isEqualTo(1); assertThat(stockQuantity()).isEqualTo(10);
    }

    /**
     * STORE-API-DB-005. Запрашивает неизвестную корзину через GET. Проверяет {@code NOT_FOUND} и отсутствие
     * новой строки корзины в БД.
     * Component-Integration (PostgreSQL в контейнере). После GET проверяем таблицу корзин. Если чтение создало
     * пустую корзину, найдём её даже при ответе 404.
     */
    @Test @DisplayName("STORE-API-DB-005: чтение отсутствующей корзины не создаёт строку")
    void rejectsMissingCart() throws Exception {
        mvc.perform(get(cartPath())).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(readDb(() -> carts.existsById(cartId) ? 1 : 0)).isZero();
    }

    /**
     * STORE-API-DB-006. Отправляет PUT для неизвестной корзины. Проверяет {@code NOT_FOUND} и отсутствие
     * созданных позиций корзины.
     * Component-Integration (PostgreSQL в контейнере). После PUT ищем позицию. Так увидим запись по неизвестному
     * номеру корзины, даже если API вернул 404.
     */
    @Test @DisplayName("STORE-API-DB-006: изменение отсутствующей корзины отклоняется без записи позиции")
    void rejectsMissingUpdate() throws Exception {
        mvc.perform(put(cartPath()+"/items/"+stockId).contentType("application/json").content(mapper.writeValueAsString(new PutItem(2,0)))).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(lineCount()).isZero(); assertThat(stockQuantity()).isEqualTo(10);
    }

    /**
     * STORE-API-DB-007. Из существующей пустой корзины пытается удалить отсутствующую позицию. Проверяет
     * {@code NOT_FOUND} и сохранение версии 0.
     * Component-Integration (PostgreSQL в контейнере). Читаем версию после отказа. Если DELETE повысил её с 0 до 1,
     * следующий запрос покупателя получит ложный конфликт.
     */
    @Test @DisplayName("STORE-API-DB-007: удаление отсутствующей позиции сохраняет версию корзины")
    void rejectsMissingDelete() throws Exception {
        insertCart();
        mvc.perform(delete(cartPath()+"/items/"+stockId).param("expectedCartVersion","0")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(lineCount()).isZero(); assertThat(cartVersion()).isZero();
    }

    /**
     * STORE-API-DB-008. Отправляет PUT с количеством 0. Проверяет {@code VALIDATION_ERROR}: позиция не
     * создаётся, версия корзины и остаток товара не меняются.
     * Component-Integration (PostgreSQL в контейнере). Проверяем, что после PUT с нулём нет позиции, версия
     * осталась 0 и все 10 единиц на месте. Ответ 400 этого не показывает.
     */
    @Test @DisplayName("STORE-API-DB-008: нулевое количество отклоняется без изменения корзины")
    void rejectsInvalidQuantity() throws Exception {
        insertCart();
        mvc.perform(put(cartPath()+"/items/"+stockId).contentType("application/json").content(mapper.writeValueAsString(new PutItem(0,0)))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(lineCount()).isZero(); assertThat(cartVersion()).isZero(); assertThat(stockQuantity()).isEqualTo(10);
    }

    /**
     * STORE-API-DB-009. Через JPA задаёт две единицы товара и версию корзины 1. Отправляет PUT с ожидаемой
     * версией 0 и проверяет конфликт; количество и версия остаются прежними.
     * Component-Integration (PostgreSQL в контейнере). Готовим версию 1 и отправляем версию 0. Повторное чтение
     * обнаружит, если вместе с ответом 409 сервис затёр чужое изменение.
     */
    @Test @DisplayName("STORE-API-DB-009: устаревшая версия отклоняется без изменения позиции")
    void rejectsStaleVersion() throws Exception {
        insertCart(); insertLine(2); writeDb(() -> carts.findById(cartId).orElseThrow().setVersion(1));
        mvc.perform(put(cartPath()+"/items/"+stockId).contentType("application/json").content(mapper.writeValueAsString(new PutItem(3,0)))).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_VERSION_CONFLICT"));
        assertThat(cartVersion()).isEqualTo(1);
        assertThat(readDb(() -> items.findById(new CartItemId(cartId, stockId)).orElseThrow().getQuantity())).isEqualTo(2);
    }

    /**
     * STORE-API-DB-010. Через JPA меняет количество товара в корзине с 2 на 3 и устанавливает версию 1. GET
     * должен вернуть новый состав и соответствующую сумму.
     * Component-Integration (PostgreSQL в контейнере). Меняем строку в обход API. Если GET вернёт старые данные,
     * увидим 240 ₽ вместо 360 ₽.
     */
    @Test @DisplayName("STORE-API-DB-010: прямое изменение позиции становится видимым при чтении")
    void readsDirectlyUpdatedLine() throws Exception {
        insertCart(); insertLine(2);
        writeDb(() -> items.findById(new CartItemId(cartId, stockId)).orElseThrow().setQuantity(3)); writeDb(() -> carts.findById(cartId).orElseThrow().setVersion(1));
        Cart cart = read(mvc.perform(get(cartPath())).andExpect(status().isOk()).andReturn(),Cart.class);
        assertThat(cart.version()).isEqualTo(1); assertThat(cart.items()).containsExactly(new CartLine(stockId,productId,"Мыло",3,"120.00","360.00"));
        assertThat(cart.totalAmount()).isEqualTo("360.00");
    }

    /**
     * STORE-API-DB-011. Удаляет позицию корзины через JPA. GET должен вернуть пустой список позиций и нулевую
     * сумму.
     * Component-Integration (PostgreSQL в контейнере). Удаляем строку в обход API. Если GET вернёт 240 ₽ вместо 0 ₽,
     * он читает старый состав.
     */
    @Test @DisplayName("STORE-API-DB-011: прямое удаление позиции становится видимым при чтении")
    void readsDirectlyDeletedLine() throws Exception {
        insertCart(); insertLine(2); writeDb(() -> items.deleteById(new CartItemId(cartId, stockId)));
        Cart cart = read(mvc.perform(get(cartPath())).andExpect(status().isOk()).andReturn(),Cart.class);
        assertThat(cart.items()).isEmpty(); assertThat(cart.totalAmount()).isEqualTo("0.00");
    }

    /**
     * STORE-API-DB-012. При подготовленных поставке и остатке запрашивает каталог. Проверяет свой товар:
     * доступно 10 единиц, цена 120.00 рублей.
     * Component-Integration (PostgreSQL в контейнере). Задаём 10 единиц по 120 ₽. По UUID проверяем, что запрос
     * каталога вернул цену и остаток именно этого товара.
     */
    @Test @DisplayName("STORE-API-DB-012: каталог возвращает все поля подготовленного остатка")
    void readsPreparedCatalog() throws Exception {
        Catalog catalog = read(mvc.perform(get("/stores/"+storeId+"/catalog")).andExpect(status().isOk()).andReturn(),Catalog.class);
        assertThat(catalog.storeId()).isEqualTo(storeId);
        assertThat(catalog.items()).containsExactly(new Stock(stockId,productId,ProductType.NON_FOOD,"Мыло","Описание","120.00","RUB",10));
    }

    /**
     * STORE-API-DB-013. Оформляет корзину с тремя единицами через POST. Проверяет списание товара, закрытие
     * корзины и сохранение заявки, доступной для чтения. Kafka в этом тесте не отправляет событие.
     * Component-Integration (PostgreSQL в контейнере). Связываем расход 3, заявку и событие на 360 ₽. Если остались
     * 7 единиц, а запись для отправки потеряна, одного ответа 202 недостаточно.
     */
    @Test @DisplayName("STORE-API-DB-013: оформление сохраняет заявку и расход в одной транзакции")
    void acceptsCart() throws Exception {
        insertCart(); insertLine(3);
        var response = mvc.perform(post(cartPath()+"/submit").header("Idempotency-Key","checkout-1").contentType("application/json").content(mapper.writeValueAsString(new SubmitInput(0)))).andExpect(status().isAccepted()).andReturn();
        Submission accepted = read(response,Submission.class);
        var event = readDb(() -> outbox.findById(accepted.eventId()).orElseThrow());
        assertThat(event.getSubmissionId()).isEqualTo(accepted.submissionId());
        assertThat(event.getPublicationStatus()).isEqualTo("PENDING");
        assertThat(mapper.readTree(event.getPayload()).at("/payload/totalAmount").asText()).isEqualTo("360.00");
        assertThat(countRows("OutboxEntity")).isOne();
        assertThat(stockQuantity()).isEqualTo(7);
        assertThat(readDb(() -> carts.findById(cartId).orElseThrow().getState())).isEqualTo("SUBMITTED");
        assertThat(readDb(() -> entities.createQuery("select count(s) from SubmissionEntity s where s.storeId = :store", Long.class).setParameter("store", storeId).getSingleResult())).isEqualTo(1);
        assertThat(readDb(() -> entities.find(StockExpenseEntity.class, new StockExpenseId(accepted.submissionId(), stockId)).getQuantity())).isEqualTo(3);
        assertThat(read(mvc.perform(get("/stores/"+storeId+"/submissions/"+accepted.submissionId())).andExpect(status().isOk()).andReturn(),Submission.class)).isEqualTo(accepted);
    }

    /**
     * STORE-API-DB-014. Повторяет оформление с теми же телом и ключом. Проверяет совпадение принятой заявки,
     * одно движение расхода и однократное уменьшение остатка.
     * Component-Integration (PostgreSQL в контейнере). Читаем расходы. Одинаковый номер заявки в двух ответах может
     * скрыть второе списание трёх единиц.
     */
    @Test @DisplayName("STORE-API-DB-014: повтор оформления возвращает ту же заявку без нового расхода")
    void replaysAcceptedCart() throws Exception {
        insertCart(); insertLine(3);
        var response = mvc.perform(post(cartPath()+"/submit").header("Idempotency-Key","checkout-1").contentType("application/json").content(mapper.writeValueAsString(new SubmitInput(0)))).andExpect(status().isAccepted()).andReturn();
        Submission accepted = read(response,Submission.class);
        Submission replay = read(mvc.perform(post(cartPath()+"/submit").header("Idempotency-Key","checkout-1").contentType("application/json").content(mapper.writeValueAsString(new SubmitInput(0)))).andExpect(status().isAccepted()).andReturn(),Submission.class);
        assertThat(replay).isEqualTo(accepted);
        assertThat(countRows("OutboxEntity")).isOne();
        assertThat(stockQuantity()).isEqualTo(7);
        assertThat(readDb(() -> carts.findById(cartId).orElseThrow().getState())).isEqualTo("SUBMITTED");
        assertThat(readDb(() -> entities.createQuery("select count(s) from SubmissionEntity s where s.storeId = :store", Long.class).setParameter("store", storeId).getSingleResult())).isEqualTo(1);
        assertThat(readDb(() -> entities.find(StockExpenseEntity.class, new StockExpenseId(accepted.submissionId(), stockId)).getQuantity())).isEqualTo(3);
        assertThat(read(mvc.perform(get("/stores/"+storeId+"/submissions/"+accepted.submissionId())).andExpect(status().isOk()).andReturn(),Submission.class)).isEqualTo(accepted);
    }
    /**
     * STORE-API-DB-015. При наличии товара только в Москве запрашивает настройки сайта.
     * Список должен включать и пустой петербургский магазин, а каталог S-2 не должен видеть товар S-1.
     * Component-Integration (PostgreSQL в контейнере). Заполняем только S-1. Если список магазинов строится по
     * остаткам, пустой S-2 исчезнет.
     */
    @Test
    void showsBothStoresRegardlessOfStock() throws Exception {
        var result = mvc.perform(get("/ui/config")).andExpect(status().isOk()).andReturn();
        UiSettings settings = read(result, UiSettings.class);
        assertThat(settings.warehouseBaseUrl()).isEqualTo("http://localhost:6791");
        assertThat(settings.stores()).containsExactly(
                new StoreOption("S-1", "Москва"), new StoreOption("S-2", "Санкт-Петербург"));
        mvc.perform(get("/stores/S-2/catalog")).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
    }

    /**
     * STORE-JPA-012. У пустого S-2 нет зависимых строк. Удаление должно отклоняться именно
     * защитой справочника. Тест в любом случае отменяет свою транзакцию.
     * Component-Integration (PostgreSQL в контейнере). Удаляем пустой S-2. Здесь нет зависимых строк, поэтому отказ
     * показывает работу защиты справочника.
     */
    @Test
    void protectsStoreWithoutStock() {
        assertThatThrownBy(() -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
            status.setRollbackOnly();
            stores.deleteById("S-2");
            stores.flush();
        })).rootCause().isInstanceOfSatisfying(java.sql.SQLException.class,
                error -> assertThat(error.getSQLState()).isEqualTo("23514"));
        assertThat(stores.findAll()).extracting(StoreScopeEntity::getStoreId)
                .containsExactlyInAnyOrder("S-1", "S-2");
    }

    /**
     * Сохраняет через JPA пустую корзину версии 0. Позиции добавляет сам сценарий отдельным вызовом.
     */
    private void insertCart() {
        writeDb(() -> carts.saveAndFlush(CartEntity.builder().cartId(cartId).storeId(storeId).version(0).state("OPEN").createdAt(clock.instant()).build()));
    }
    /**
     * Сохраняет через JPA одну позицию своей корзины с указанным количеством.
     *
     * @param quantity количество единиц товара
     */
    private void insertLine(int quantity) {
        writeDb(() -> items.saveAndFlush(CartItemEntity.builder().storeId(storeId).cartId(cartId).stockItemId(stockId).quantity(quantity).build()));
    }
    /**
     * Возвращает адрес API для собственной корзины теста.
     *
     * @return адрес API собственной корзины
     */
    private String cartPath() { return "/stores/" + storeId + "/carts/" + cartId; }
    /**
     * Читает JSON-ответ в модель указанного типа. Проверки полей и бизнес-ожиданий остаются в сценарии.
     *
     * @param <T> тип модели, которую нужно прочитать из JSON
     * @param result результат обработки запроса MockMvc с JSON-телом ответа
     * @param type Java-класс модели, в которую нужно прочитать JSON
     * @return объект указанного типа, прочитанный из JSON
     */
    private <T> T read(MvcResult result, Class<T> type) throws Exception { return mapper.readValue(result.getResponse().getContentAsString(StandardCharsets.UTF_8), type); }
    /**
     * Читает версию корзины в отдельной транзакции JPA после завершения операции сервиса.
     *
     * @return текущая версия собственной корзины
     */
    private long cartVersion() { return readDb(() -> carts.findById(cartId).orElseThrow().getVersion()); }
    /**
     * Считает строки позиций своей корзины в БД. Ноль позволяет проверить отсутствие записи после отказа или
     * удаления.
     *
     * @return число позиций собственной корзины
     */
    private int lineCount() { return readDb(() -> Math.toIntExact(entities.createQuery("select count(c) from CartItemEntity c where c.cartId = :cart", Long.class).setParameter("cart", cartId).getSingleResult())); }
    /**
     * Читает доступное количество своего товара из БД для проверки, что операция с корзиной не списала
     * остаток.
     *
     * @return текущее доступное количество своего товара
     */
    private int stockQuantity() { return readDb(() -> stocks.findById(stockId).orElseThrow().getAvailableQuantity()); }

    /**
     * STORE-JPA-001. Получает новую дорогую поставку раньше старой; повторяет событие и ту же поставку
     * с новым eventId. Проверяет два прихода, один остаток и сохранение более новой цены.
     * Component-Integration (PostgreSQL в контейнере). Применяем поставку № 3 раньше № 2. Ждём 15 единиц по 240 ₽.
     * Цена 120 ₽ выдаст ошибку порядка, лишнее движение выдаст повторный приход.
     */
    @Test
    void appliesDeliveriesOnceWithoutRevertingPrice() {
        GoodsEvent newer = delivery("D-3", 3, "200.00", "240.00", 2);
        GoodsEvent older = delivery("D-2", 2, "100.00", "120.00", 3);
        String topic = "goods-" + storeId;
        goods.receive(topic, 0, 1, storeId, codec.json(newer));
        goods.receive(topic, 0, 2, storeId, codec.json(older));
        assertThat(stockQuantity()).isEqualTo(15);
        assertThat(readDb(() -> stocks.findById(stockId).orElseThrow().getUnitPrice())).isEqualByComparingTo("240.00");
        goods.receive(topic, 0, 3, storeId, codec.json(newer));
        assertThat(stockQuantity()).isEqualTo(15);
        GoodsEvent replay = new GoodsEvent(UUID.randomUUID(), newer.eventType(), newer.schemaVersion(),
                newer.occurredAt(), newer.storeId(), newer.payload());
        goods.receive(topic, 0, 4, storeId, codec.json(replay));
        assertThat(stockQuantity()).isEqualTo(15);
        assertThat(readDb(() -> stocks.findById(stockId).orElseThrow().getUnitPrice())).isEqualByComparingTo("240.00");
        assertThat(readDb(() -> stocks.findById(stockId).orElseThrow().getLastDeliverySequence())).isEqualTo(3);
        assertThat(countRows("ReceiptEntity")).isEqualTo(3);
        assertThat(countRows("StockMovementEntity")).isEqualTo(2);
        assertThat(countRows("ProcessedEventEntity")).isEqualTo(3);
    }

    /**
     * STORE-JPA-011. Принимает новый продукт: persist/flush сохраняют приход до остатка и движения с внешними ключами.
     * Component-Integration (PostgreSQL в контейнере). Если Hibernate запишет движение раньше прихода, внешний ключ
     * не даст вставить строку. Подмена хранилища скроет ошибку порядка.
     */
    @Test
    void createsInventoryForNewProduct() {
        String newProductId = "b1000000-0000-4000-8000-000000000002";
        PostedLine line = new PostedLine("L-1", newProductId.toUpperCase(java.util.Locale.ROOT),
                ProductType.DRINKS_AND_ALCOHOL, "Сок", "Яблочный", 4,
                "50.00", "RUB", "0.20", UUID.randomUUID(), 1, "60.00");
        PostedPayload payload = new PostedPayload("D-new", 2, clock.instant(), clock.instant(), List.of(line));
        GoodsEvent input = new GoodsEvent(UUID.randomUUID(), "GoodsPosted", 1, payload.postedAt(), storeId, payload);
        goods.receive("goods-" + storeId, 0, 9, storeId, codec.json(input));
        var inventory = readDb(() -> stocks.findByStoreIdOrderByProductId(storeId,
                org.springframework.data.domain.PageRequest.of(0, 1001)).stream()
                .filter(entity -> entity.getProductId().equals(newProductId))
                .map(entity -> new Stock(entity.getStockItemId(), entity.getProductId(), entity.getProductType(),
                        entity.getShortName(), entity.getDescription(), entity.getUnitPrice().toPlainString(),
                        entity.getCurrency(), entity.getAvailableQuantity())).toList());
        assertThat(inventory).hasSize(1);
        assertThat(inventory.getFirst().productType()).isEqualTo(ProductType.DRINKS_AND_ALCOHOL);
        assertThat(inventory.getFirst().availableQuantity()).isEqualTo(4);
        assertThat(inventory.getFirst().unitPrice()).isEqualTo("60.00");
        assertThat(stockQuantity()).isEqualTo(10);
        assertThat(countRows("ReceiptEntity")).isEqualTo(2);
        assertThat(countRows("StockMovementEntity")).isEqualTo(1);
        assertThat(countRows("ProcessedEventEntity")).isEqualTo(1);
    }

    /**
     * STORE-JPA-002. Дважды принимает неверный JSON с теми же координатами; диагностика сохраняется один раз.
     * Component-Integration (PostgreSQL в контейнере). Дважды передаём одни координаты и считаем строки. Два вызова
     * должны оставить одну запись и пройти без ошибки уникальности.
     */
    @Test
    void deduplicatesDiagnosticCoordinates() {
        String topic = "invalid-" + storeId;
        goods.receive(topic, 0, 7, storeId, "{}");
        goods.receive(topic, 0, 7, storeId, "{}");
        assertThat(readDb(() -> entities.find(IncomingDiagnosticEntity.class,
                new IncomingDiagnosticId(topic, 0, 7L)).getCode())).isEqualTo("VALIDATION_ERROR");
        assertThat(readDb(() -> entities.createQuery("select count(d) from IncomingDiagnosticEntity d where d.topic = :topic", Long.class)
                .setParameter("topic", topic).getSingleResult())).isEqualTo(1);
        assertThat(stockQuantity()).isEqualTo(10);
    }

    /**
     * STORE-JPA-003. Оформляет 11 единиц при остатке 10; отказ не создаёт принятие, расход или outbox.
     * Component-Integration (PostgreSQL в контейнере). Ищем следы покупки 11 единиц из 10. Увидим частичное
     * списание или запись в очереди даже при верном отказе.
     */
    @Test
    void insufficientStockLeavesNoAcceptanceWrites() {
        insertCart();
        insertLine(11);
        assertThatThrownBy(() -> submissions.submit(storeId, cartId, "not-enough", new SubmitInput(0)))
                .isInstanceOfSatisfying(ShopException.class, error -> assertThat(error.code()).isEqualTo("INSUFFICIENT_STOCK"));
        assertThat(stockQuantity()).isEqualTo(10);
        assertThat(cartVersion()).isZero();
        assertThat(countRows("SubmissionEntity")).isZero();
        assertThat(countRows("StockExpenseEntity")).isZero();
        assertThat(countRows("OutboxEntity")).isZero();
    }

    /**
     * STORE-JPA-004. Сохраняет принятие, расход, outbox и закрытие, затем нарушает UNIQUE расхода после flush/clear.
     * Ошибка БД откатывает уже отправленные SQL и изменения управляемых сущностей одной транзакции.
     * Component-Integration (PostgreSQL в контейнере). Нарушаем UNIQUE после отправки SQL. Если часть изменений уже
     * зафиксирована отдельно, после отката увидим её в таблицах.
     */
    @Test
    void flushFailureRollsBackEveryAcceptanceWrite() {
        insertCart();
        UUID submission = UUID.randomUUID();
        UUID event = UUID.randomUUID();
        Timestamp now = Timestamp.from(clock.instant());
        assertThatThrownBy(() -> writeDb(() -> {
            submissionRepository.insertSubmission(submission, storeId, cartId, "rollback", "a".repeat(64), 0, event, now, "{}");
            submissionRepository.deductStock(3, storeId, stockId);
            submissionRepository.insertExpense(storeId, submission, stockId, 3, new BigDecimal("120.00"), now);
            submissionRepository.insertOutbox(event, submission, storeId, "{}", now);
            submissionRepository.closeCart(storeId, cartId);
            entities.flush();
            entities.clear();
            submissionRepository.insertExpense(storeId, submission, stockId, 3, new BigDecimal("120.00"), now);
        })).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(stockQuantity()).isEqualTo(10);
        assertThat(cartVersion()).isZero();
        assertThat(countRows("SubmissionEntity")).isZero();
        assertThat(countRows("StockExpenseEntity")).isZero();
        assertThat(countRows("OutboxEntity")).isZero();
        assertThat(readDb(() -> carts.findById(cartId).orElseThrow().getState())).isEqualTo("OPEN");
    }

    /**
     * STORE-JPA-005. Две корзины одновременно оформляют последнюю единицу в отдельных транзакциях.
     * Один запрос принимается, второй получает нехватку; отрицательного и двойного расхода нет.
     * Component-Integration (PostgreSQL в контейнере). Держим последнюю единицу под блокировкой, пока обе покупки
     * её ждут. После снятия блокировки пройти должна только одна.
     */
    @Test
    void concurrentCheckoutHasOneWinnerForLastUnit() throws Exception {
        insertCart();
        insertLine(1);
        UUID otherCart = UUID.randomUUID();
        writeDb(() -> {
            stocks.findById(stockId).orElseThrow().setAvailableQuantity(1);
            carts.saveAndFlush(CartEntity.builder().cartId(otherCart).storeId(storeId).version(0).state("OPEN").createdAt(clock.instant()).build());
            items.saveAndFlush(CartItemEntity.builder().cartId(otherCart).stockItemId(stockId).storeId(storeId).quantity(1).build());
        });
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var attempts = readDb(() -> {
                stocks.lockStock(storeId, stockId).orElseThrow();
                var first = executor.submit(() -> submitResult(cartId, "first"));
                var second = executor.submit(() -> submitResult(otherCart, "second"));
                waitForBlockedPair("inventory");
                return List.of(first, second);
            });
            assertThat(List.of(attempts.getFirst().get(10, TimeUnit.SECONDS), attempts.getLast().get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("ACCEPTED", "INSUFFICIENT_STOCK");
        }
        assertThat(stockQuantity()).isZero();
        assertThat(countRows("SubmissionEntity")).isEqualTo(1);
        assertThat(countRows("StockExpenseEntity")).isEqualTo(1);
        assertThat(countRows("OutboxEntity")).isEqualTo(1);
    }

    /**
     * STORE-JPA-006. Два одновременных одинаковых запроса получают одну заявку и один расход.
     * Component-Integration (PostgreSQL в контейнере). Блокируем корзину и ждём, пока оба запроса попытаются её
     * захватить. Если после снятия блокировки каждый спишет по 3, останется 4 единицы вместо 7.
     */
    @Test
    void concurrentSameKeyReturnsOneSubmission() throws Exception {
        insertCart();
        insertLine(3);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var attempts = readDb(() -> {
                carts.lockCart(storeId, cartId).orElseThrow();
                var first = executor.submit(() -> submissions.submit(storeId, cartId, "same-key", new SubmitInput(0)));
                var second = executor.submit(() -> submissions.submit(storeId, cartId, "same-key", new SubmitInput(0)));
                waitForBlockedPair("carts");
                return List.of(first, second);
            });
            assertThat(attempts.getFirst().get(10, TimeUnit.SECONDS)).isEqualTo(attempts.getLast().get(10, TimeUnit.SECONDS));
        }
        assertThat(stockQuantity()).isEqualTo(7);
        assertThat(countRows("SubmissionEntity")).isEqualTo(1);
        assertThat(countRows("StockExpenseEntity")).isEqualTo(1);
        assertThat(countRows("OutboxEntity")).isEqualTo(1);
    }

    /**
     * STORE-JPA-007. Первый работник держит строку outbox под блокировкой; второй пропускает её,
     * не ждёт освобождения и не получает событие. После commit событие снова доступно.
     * Component-Integration (PostgreSQL в контейнере). Одна транзакция держит событие. Вторая должна сразу
     * пропустить его. Без SKIP LOCKED она зависнет в ожидании первой.
     */
    @Test
    void outboxSkipsRowLockedByAnotherTransaction() throws Exception {
        insertCart();
        insertLine(3);
        Submission accepted = submissions.submit(storeId, cartId, "skip-locked", new SubmitInput(0));
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var holder = executor.submit(() -> writeDb(() -> {
                assertThat(outbox.lockDue(clock.instant(), clock.instant())).extracting(OutboxEntity::getEventId)
                        .containsExactly(accepted.eventId());
                locked.countDown();
                try {
                    assertThat(release.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(failure);
                }
            }));
            try {
                assertThat(locked.await(5, TimeUnit.SECONDS)).isTrue();
                var claimant = executor.submit(submissionTransactions::claimOutbox);
                assertThat(claimant.get(3, TimeUnit.SECONDS)).isEmpty();
            } finally {
                release.countDown();
            }
            holder.get(5, TimeUnit.SECONDS);
        }
        assertThat(submissionTransactions.claimOutbox()).isPresent();
    }

    /**
     * STORE-JPA-008. Истёкшую попытку получает новый владелец; подтверждение старого токена не меняет статус.
     * Повтор захвата не списывает товар; публикация новым токеном сохраняет PUBLISHED в новом контексте.
     * Component-Integration (PostgreSQL в контейнере). Отдаём событие второму отправителю. Если UPDATE не сверит
     * токен, первый отправитель ошибочно отметит его как опубликованное.
     */
    @Test
    void expiredLeaseRejectsStaleAcknowledgement() {
        insertCart();
        insertLine(3);
        Submission accepted = submissions.submit(storeId, cartId, "lease", new SubmitInput(0));
        OutboxWork old = submissionTransactions.claimOutbox().orElseThrow();
        assertThat(submissionTransactions.claimOutbox()).isEmpty();
        writeDb(() -> outbox.findById(accepted.eventId()).orElseThrow().setLeaseUntil(clock.instant().minusSeconds(1)));
        OutboxWork current = submissionTransactions.claimOutbox().orElseThrow();
        assertThat(current.eventId()).isEqualTo(old.eventId());
        assertThat(current.payload()).isEqualTo(old.payload());
        assertThat(current.leaseToken()).isNotEqualTo(old.leaseToken());
        assertThat(current.attemptCount()).isEqualTo(2);
        submissionTransactions.published(old);
        assertThat(submissionTransactions.view(storeId, accepted.submissionId()).publicationStatus()).isEqualTo("PENDING");
        submissionTransactions.published(current);
        assertThat(submissionTransactions.view(storeId, accepted.submissionId()).publicationStatus()).isEqualTo("PUBLISHED");
        assertThat(stockQuantity()).isEqualTo(7);
        assertThat(countRows("StockExpenseEntity")).isEqualTo(1);
    }

    /**
     * STORE-JPA-009. Отказ отправки освобождает токен и назначает backoff без повторного списания.
     * Component-Integration (PostgreSQL в контейнере). Повторно забираем событие после ошибки. Сверяем срок
     * повтора, идентификатор и тело, чтобы заметить потерю или подмену заявки.
     */
    @Test
    void failedSendSchedulesRetryWithoutNewExpense() {
        insertCart();
        insertLine(3);
        Submission accepted = submissions.submit(storeId, cartId, "retry", new SubmitInput(0));
        OutboxWork work = submissionTransactions.claimOutbox().orElseThrow();
        submissionTransactions.failedSend(work);
        assertThat(readDb(() -> outbox.findById(accepted.eventId()).orElseThrow().getLeaseToken())).isNull();
        assertThat(readDb(() -> outbox.findById(accepted.eventId()).orElseThrow().getNextAttemptAt()))
                .isEqualTo(clock.instant().plusSeconds(1));
        assertThat(submissionTransactions.claimOutbox()).isEmpty();
        writeDb(() -> outbox.findById(accepted.eventId()).orElseThrow().setNextAttemptAt(clock.instant()));
        var retry = submissionTransactions.claimOutbox().orElseThrow();
        assertThat(retry.eventId()).isEqualTo(work.eventId());
        assertThat(retry.payload()).isEqualTo(work.payload());
        assertThat(retry.attemptCount()).isEqualTo(2);
        assertThat(stockQuantity()).isEqualTo(7);
        assertThat(countRows("StockExpenseEntity")).isEqualTo(1);
    }

    /**
     * STORE-JPA-010. Первое оформление держит незакоммиченный UNIQUE ключ; другая корзина с отдельным
     * остатком доходит до конфликтующей вставки. После commit победителя Hibernate выдаёт 23505,
     * проигравшая транзакция откатывается, а чтение в REQUIRES_NEW возвращает IDEMPOTENCY_KEY_REUSED.
     * Component-Integration (PostgreSQL в контейнере). Сталкиваем две вставки с одним ключом. После ошибки 23505
     * прежняя транзакция прервана, прочитать победителя можно только в новой.
     */
    @Test
    void uniqueKeyRaceRollsBackAndReadsWinnerInNewTransaction() throws Exception {
        insertCart();
        insertLine(3);
        UUID otherCart = UUID.randomUUID();
        UUID otherStock = UUID.randomUUID();
        UUID acceptedId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        writeDb(() -> {
            stocks.saveAndFlush(InventoryEntity.builder().stockItemId(otherStock).storeId(storeId).productId(UUID.randomUUID().toString())
                    .productType(ProductType.NON_FOOD).shortName("Другой товар").description("").unitPrice(new BigDecimal("120.00"))
                    .currency("RUB").availableQuantity(10).lastDeliverySequence(1).build());
            carts.saveAndFlush(CartEntity.builder().cartId(otherCart).storeId(storeId).state("OPEN").version(0).createdAt(clock.instant()).build());
            items.saveAndFlush(CartItemEntity.builder().cartId(otherCart).stockItemId(otherStock).storeId(storeId).quantity(3).build());
        });
        CountDownLatch inserted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        var blockingPid = new java.util.concurrent.atomic.AtomicInteger();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var winner = executor.submit(() -> writeDb(() -> {
                blockingPid.set(((Number) entities.createNativeQuery("select pg_backend_pid()").getSingleResult()).intValue());
                Timestamp now = Timestamp.from(clock.instant());
                Cart snapshot = new Cart(storeId, cartId, 1, "SUBMITTED",
                        List.of(new CartLine(stockId, productId, "Мыло", 3, "120.00", "360.00")), "360.00", "RUB", acceptedId);
                submissionRepository.lockCart(storeId, cartId);
                submissionRepository.lockStockLines(storeId, cartId);
                submissionRepository.insertSubmission(acceptedId, storeId, cartId, "race-key",
                        codec.submissionFingerprint(storeId, cartId, 0), 0, eventId, now, codec.json(snapshot));
                submissionRepository.deductStock(3, storeId, stockId);
                submissionRepository.insertExpense(storeId, acceptedId, stockId, 3, new BigDecimal("120.00"), now);
                submissionRepository.insertOutbox(eventId, acceptedId, storeId, "{}", now);
                submissionRepository.closeCart(storeId, cartId);
                entities.flush();
                inserted.countDown();
                try {
                    assertThat(release.await(15, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(failure);
                }
            }));
            try {
                assertThat(inserted.await(5, TimeUnit.SECONDS)).isTrue();
                var loser = executor.submit(() -> submitResult(otherCart, "race-key"));
                org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(8)).until(() -> readDb(() ->
                        ((Number) entities.createNativeQuery("""
                                select count(*) from pg_stat_activity
                                where :blocker = any(pg_blocking_pids(pid)) and query ilike '%insert into submissions%'
                                """).setParameter("blocker", blockingPid.get()).getSingleResult()).longValue()) == 1);
                release.countDown();
                winner.get(5, TimeUnit.SECONDS);
                assertThat(loser.get(5, TimeUnit.SECONDS)).isEqualTo("IDEMPOTENCY_KEY_REUSED");
            } finally {
                release.countDown();
            }
        }
        assertThat(stockQuantity()).isEqualTo(7);
        assertThat(readDb(() -> stocks.findById(otherStock).orElseThrow().getAvailableQuantity())).isEqualTo(10);
        assertThat(readDb(() -> carts.findById(otherCart).orElseThrow().getState())).isEqualTo("OPEN");
        assertThat(countRows("SubmissionEntity")).isEqualTo(1);
        assertThat(countRows("StockExpenseEntity")).isEqualTo(1);
        assertThat(countRows("OutboxEntity")).isEqualTo(1);
    }

    /**
     * К3. Component-Integration (PostgreSQL в контейнере). Принимаем 3 единицы, затем присылаем 7 под тем же
     * номером. Ждём запись о конфликте, одно движение и остаток 13.
     */
    @Test
    void conflictingReceiptDoesNotChangeInventory() {
        String topic = "goods-" + storeId;
        goods.receive(topic, 0, 1, storeId, codec.json(delivery("D-2", 2, "100.00", "120.00", 3)));
        assertThat(stockQuantity()).isEqualTo(13);

        goods.receive(topic, 0, 2, storeId, codec.json(delivery("D-2", 2, "100.00", "120.00", 7)));

        assertThat(readDb(() -> entities.find(IncomingDiagnosticEntity.class, new IncomingDiagnosticId(topic, 0, 2L))
                .getCode())).isEqualTo("DELIVERY_CONTENT_CONFLICT");
        assertThat(stockQuantity()).isEqualTo(13);
        assertThat(countRows("StockMovementEntity")).isOne();
        assertThat(countRows("ReceiptEntity")).isEqualTo(2);
    }

    /**
     * Р2. Component-Integration (PostgreSQL в контейнере). Две корзины берут по 5 из 5. В первой меняем 2 на 5,
     * затем просим 6. После отказа в обеих по 5, у первой версия 2, на складе 5.
     */
    @Test
    void independentCartsCanEachHoldTheFullStock() {
        writeDb(() -> stocks.findById(stockId).orElseThrow().setAvailableQuantity(5));
        var a = cartService.create(storeId);
        var b = cartService.create(storeId);
        cartService.put(storeId, a.cartId(), stockId, new PutItem(2, 0));
        cartService.put(storeId, b.cartId(), stockId, new PutItem(5, 0));
        cartService.put(storeId, a.cartId(), stockId, new PutItem(5, 1));

        assertThatThrownBy(() -> cartService.put(storeId, a.cartId(), stockId, new PutItem(6, 2)))
                .isInstanceOfSatisfying(ShopException.class, error -> {
                    assertThat(error.status()).isEqualTo(409);
                    assertThat(error.code()).isEqualTo("INSUFFICIENT_STOCK");
                });
        var first = cartService.get(storeId, a.cartId());
        var second = cartService.get(storeId, b.cartId());
        assertThat(first.items()).extracting(CartLine::quantity).containsExactly(5);
        assertThat(second.items()).extracting(CartLine::quantity).containsExactly(5);
        assertThat(first.version()).isEqualTo(2);
        assertThat(second.version()).isOne();
        assertThat(stockQuantity()).isEqualTo(5);
    }

    /**
     * Р4. Component-Integration (PostgreSQL в контейнере). Блокируем корзину до прихода двух записей с версией 0.
     * Принята одна. Версия 1 и количество 2 или 4 должны соответствовать победителю.
     */
    @Test
    void concurrentChangesAcceptOnlyOneVersion() throws Exception {
        insertCart();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var attempts = readDb(() -> {
                carts.lockCart(storeId, cartId).orElseThrow();
                var first = executor.submit(() -> updateResult(2));
                var second = executor.submit(() -> updateResult(4));
                waitForBlockedPair("carts");
                return List.of(first, second);
            });
            var first = attempts.getFirst().get(10, TimeUnit.SECONDS);
            var second = attempts.getLast().get(10, TimeUnit.SECONDS);
            assertThat(List.of(first, second)).containsExactlyInAnyOrder("ACCEPTED", "CART_VERSION_CONFLICT");
            int expected = first.equals("ACCEPTED") ? 2 : 4;
            assertThat(cartService.get(storeId, cartId).items()).extracting(CartLine::quantity).containsExactly(expected);
        }
        assertThat(cartVersion()).isOne();
        assertThat(stockQuantity()).isEqualTo(10);
    }

    /**
     * О2. Component-Integration (PostgreSQL в контейнере). Второй покупатель забирает весь рис. После отказа
     * первому сверяем оба остатка. В расходах должна остаться только покупка риса.
     */
    @Test
    void shortageOfOneProductRejectsTheEntireCart() throws Exception {
        UUID other = UUID.fromString("2" + UUID.randomUUID().toString().substring(1));
        writeDb(() -> stocks.saveAndFlush(InventoryEntity.builder().stockItemId(other).storeId(storeId)
                .productId(UUID.randomUUID().toString()).productType(ProductType.DRY_FOOD)
                .shortName("Рис").description("").currency("RUB").availableQuantity(1).unitPrice(new BigDecimal("103.00"))
                .lastDeliverySequence(1).build()));
        insertCart();
        cartService.put(storeId, cartId, stockId, new PutItem(3, 0));
        cartService.put(storeId, cartId, other, new PutItem(1, 1));
        var buyer = cartService.create(storeId);
        cartService.put(storeId, buyer.cartId(), other, new PutItem(1, 0));
        var previous = submissions.submit(storeId, buyer.cartId(), "buyer", new SubmitInput(1));

        mvc.perform(post(cartPath() + "/submit").header("Idempotency-Key", "too-late")
                        .contentType("application/json").content("{\"expectedCartVersion\":2}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("INSUFFICIENT_STOCK"));

        assertThat(stockQuantity()).isEqualTo(10);
        assertThat(readDb(() -> stocks.findById(other).orElseThrow().getAvailableQuantity())).isZero();
        assertThat(readDb(() -> carts.findById(cartId).orElseThrow().getState())).isEqualTo("OPEN");
        assertThat(cartVersion()).isEqualTo(2);
        assertThat(lineCount()).isEqualTo(2);
        assertThat(countRows("SubmissionEntity")).isOne();
        assertThat(countRows("StockExpenseEntity")).isOne();
        assertThat(countRows("OutboxEntity")).isOne();
        assertThat(readDb(() -> outbox.findById(previous.eventId()).orElseThrow().getSubmissionId()))
                .isEqualTo(previous.submissionId());
    }

    /**
     * О4. Component-Integration (PostgreSQL в контейнере). Запрещаем вставку в очередь событий. Если списание
     * прошло отдельной транзакцией, после ошибки останется 7 единиц вместо 10.
     */
    @Test
    void rejectedOutboxWriteRollsBackCheckout() {
        insertCart();
        insertLine(3);
        writeDb(() -> entities.createNativeQuery(
                "ALTER TABLE store_outbox ADD CONSTRAINT test_reject_outbox CHECK (store_id <> 'S-1')").executeUpdate());
        try {
            assertThatThrownBy(() -> submissions.submit(storeId, cartId, "rollback-outbox", new SubmitInput(0)))
                    .hasStackTraceContaining("test_reject_outbox");
        } finally {
            writeDb(() -> entities.createNativeQuery("ALTER TABLE store_outbox DROP CONSTRAINT test_reject_outbox")
                    .executeUpdate());
        }
        assertThat(stockQuantity()).isEqualTo(10);
        assertThat(readDb(() -> carts.findById(cartId).orElseThrow().getState())).isEqualTo("OPEN");
        assertThat(cartVersion()).isZero();
        assertThat(lineCount()).isOne();
        assertThat(countRows("StockExpenseEntity")).isZero();
        assertThat(countRows("SubmissionEntity")).isZero();
        assertThat(countRows("OutboxEntity")).isZero();
    }

    /**
     * О5. Component-Integration (PostgreSQL в контейнере). Изменяем корзину до версии 1 и оформляем версию 0. После
     * 409 проверяем прежние 10 единиц, отсутствие заявки, расхода и события.
     */
    @Test
    void staleCheckoutCannotSpendStock() throws Exception {
        insertCart();
        cartService.put(storeId, cartId, stockId, new PutItem(3, 0));
        mvc.perform(post(cartPath() + "/submit").header("Idempotency-Key", "stale")
                        .contentType("application/json").content("{\"expectedCartVersion\":0}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_VERSION_CONFLICT"));
        assertThat(cartVersion()).isOne();
        assertThat(stockQuantity()).isEqualTo(10);
        assertThat(countRows("SubmissionEntity")).isZero();
        assertThat(countRows("StockExpenseEntity")).isZero();
        assertThat(countRows("OutboxEntity")).isZero();
    }

    /**
     * Д2. Component-Integration (PostgreSQL в контейнере). Сохраняем покупку и меняем только версию или только
     * ключ. Проверяем причину отказа и один расход. Два ответа 409 этого не докажут.
     * @param key исходный либо новый ключ
     * @param version версия, указанная при повторе
     * @param code ожидаемая причина конфликта
     */
    @ParameterizedTest
    @CsvSource({"accepted, 1, IDEMPOTENCY_KEY_REUSED", "another, 0, CART_ALREADY_SUBMITTED"})
    void rejectsChangedReplay(String key, int version, String code) throws Exception {
        insertCart();
        insertLine(3);
        var original = submissions.submit(storeId, cartId, "accepted", new SubmitInput(0));
        mvc.perform(post(cartPath() + "/submit").header("Idempotency-Key", key)
                        .contentType("application/json").content(mapper.writeValueAsString(new SubmitInput(version))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value(code));
        assertThat(stockQuantity()).isEqualTo(7);
        assertThat(countRows("SubmissionEntity")).isOne();
        assertThat(countRows("StockExpenseEntity")).isOne();
        assertThat(countRows("OutboxEntity")).isOne();
        assertThat(submissionTransactions.view(storeId, original.submissionId())).isEqualTo(original);
    }

    /**
     * К5. Component-Integration (PostgreSQL в контейнере). Создаём заявку в S-1. Чужие корзина, заявка и товар
     * недоступны в S-2. Пропущенный фильтр по магазину откроет доступ по UUID.
     */
    @Test
    void hidesCartSubmissionAndStockOfAnotherStore() throws Exception {
        insertCart();
        insertLine(3);
        var accepted = submissions.submit(storeId, cartId, "isolation", new SubmitInput(0));
        var originalCart = cartService.get(storeId, cartId);
        try {
            var other = cartService.create("S-2");
            mvc.perform(get("/stores/S-2/carts/{id}", cartId))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
            mvc.perform(get("/stores/S-2/submissions/{id}", accepted.submissionId()))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
            mvc.perform(put("/stores/S-2/carts/{cart}/items/{stock}", other.cartId(), stockId)
                            .contentType("application/json").content(mapper.writeValueAsString(new PutItem(1, 0))))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));

            assertThat(cartService.get("S-2", other.cartId())).isEqualTo(other);
            assertThat(cartService.get(storeId, cartId)).isEqualTo(originalCart);
            assertThat(submissionTransactions.view(storeId, accepted.submissionId())).isEqualTo(accepted);
            assertThat(stockQuantity()).isEqualTo(7);
        } finally {
            clearStoreData("S-2");
        }
    }

    /**
     * Д4. Component-Integration (PostgreSQL в контейнере). Оформляем покупки в S-1 и S-2 с одним ключом. Если UNIQUE задан
     * без магазина, вторая покупка не пройдёт. Ждём две заявки и остатки 7 и 3.
     */
    @Test
    void scopesCheckoutKeyByStore() {
        insertCart();
        insertLine(3);
        var first = submissions.submit(storeId, cartId, "same", new SubmitInput(0));
        var spb = new PostedLine("L-1", productId, ProductType.NON_FOOD, "Мыло", "",
                4, "100.00", "RUB", "0.21", UUID.randomUUID(), 1, "121.00");
        var payload = new PostedPayload("D-2", 2, clock.instant(), clock.instant(), List.of(spb));
        var event = new GoodsEvent(UUID.randomUUID(), "GoodsPosted", 1, clock.instant(), "S-2", payload);
        try {
            goods.receive("goods-S-2", 0, 1, "S-2", codec.json(event));
            var otherStock = cartService.catalog("S-2").items().getFirst().stockItemId();
            var otherCart = cartService.create("S-2").cartId();
            cartService.put("S-2", otherCart, otherStock, new PutItem(1, 0));
            var second = submissions.submit("S-2", otherCart, "same", new SubmitInput(1));

            assertThat(second.submissionId()).isNotEqualTo(first.submissionId());
            assertThat(second.storeId()).isEqualTo("S-2");
            assertThat(stockQuantity()).isEqualTo(7);
            assertThat(readDb(() -> stocks.findById(otherStock).orElseThrow().getAvailableQuantity())).isEqualTo(3);
            assertThat(readDb(() -> entities.find(StockExpenseEntity.class, new StockExpenseId(second.submissionId(), otherStock))
                    .getQuantity())).isOne();
        } finally {
            clearStoreData("S-2");
        }
    }

    /**
     * Меняет количество с исходной версией 0 в отдельном потоке.
     * @param quantity количество, отличающее эту попытку от соседней
     * @return признак принятия или код бизнес-ошибки. Ошибки БД передаются вызывающему тесту
     */
    private String updateResult(int quantity) {
        try {
            cartService.put(storeId, cartId, stockId, new PutItem(quantity, 0));
            return "ACCEPTED";
        } catch (ShopException error) {
            return error.code();
        }
    }

    /**
     * Пока тест удерживает строку, отдельное подключение наблюдает в PostgreSQL обе ожидающие операции.
     * @param table таблица, к которой обращаются два запроса из текущего теста в изолированной базе
     */
    private void waitForBlockedPair(String table) {
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(8)).until(() -> readDb(() ->
                ((Number) entities.createNativeQuery("""
                        SELECT count(*) FROM pg_stat_activity
                        WHERE datname=current_database() AND wait_event_type='Lock' AND query ILIKE :fragment
                        """).setParameter("fragment", "%" + table + "%").getSingleResult()).intValue()) == 2);
    }

    /**
     * Создаёт явное GoodsPosted для своего продукта с заданной ценой и порядком приёмки.
     * @param deliveryId поставка
     * @param sequence порядок первой приёмки
     * @param purchasePrice закупочная цена
     * @param salePrice проверяемая продажная цена при наценке 20 процентов
     * @param quantity количество прихода
     * @return независимое событие с новым eventId
     */
    private GoodsEvent delivery(String deliveryId, long sequence, String purchasePrice, String salePrice, int quantity) {
        PostedLine line = new PostedLine("L-1", productId, ProductType.NON_FOOD, "Мыло", "Описание", quantity,
                purchasePrice, "RUB", "0.20", UUID.randomUUID(), 1, salePrice);
        PostedPayload payload = new PostedPayload(deliveryId, sequence, clock.instant(), clock.instant(), List.of(line));
        return new GoodsEvent(UUID.randomUUID(), "GoodsPosted", 1, clock.instant(), storeId, payload);
    }

    /**
     * Возвращает бизнес-результат конкурентного оформления, не скрывая неожиданных ошибок БД.
     * @param cart корзина
     * @param key ключ повтора
     * @return ACCEPTED или код ShopException
     */
    private String submitResult(UUID cart, String key) {
        try {
            submissions.submit(storeId, cart, key, new SubmitInput(0));
            return "ACCEPTED";
        } catch (ShopException failure) {
            return failure.code();
        }
    }

    /**
     * Считает записи своего магазина в новом контексте; используется для атомарности и дедупликации.
     * @param entity имя проверяемой JPA-сущности из сценария
     * @return число сохранённых записей
     */
    private long countRows(String entity) {
        return readDb(() -> entities.createQuery("select count(e) from " + entity + " e where e.storeId = :store", Long.class)
                .setParameter("store", storeId).getSingleResult());
    }

    /**
     * Фиксирует подготовку или прямое изменение через JPA; откат при ошибке не затрагивает другие тесты.
     * @param action действие над управляемыми сущностями своего магазина
     */
    private void writeDb(Runnable action) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> action.run());
    }

    /**
     * Читает состояние после завершения бизнес-операции в новом контексте JPA без кеша предыдущего вызова.
     * @param action чтение скалярных значений или DTO
     * @param <T> тип результата
     * @return значение, прочитанное из PostgreSQL
     */
    private <T> T readDb(Supplier<T> action) {
        return new TransactionTemplate(transactions).execute(status -> action.get());
    }
}
