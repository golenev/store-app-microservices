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
import com.shop.store.service.AdminUsers;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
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
 * Проверяем, что магазин записал в базу после поставки, изменения корзины и оформления покупки. MockMvc
 * передаёт запросы контроллерам без открытия сетевого порта. Flyway создаёт таблицы в отдельном контейнере
 * PostgreSQL, Hibernate проверяет их структуру. Готовим данные, выполняем операцию и читаем результат в
 * отдельных транзакциях. Kafka и базы стенда не используем.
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
    @Autowired private AdminUserRepository administrators;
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
     * Component-Integration. На чистой схеме запускаем создание администратора два раза с разными паролями.
     * Проверяем через PostgreSQL, что хранится только первый хеш, а повторный запуск не снимает блокировку.
     */
    @Test
    @DisplayName("При повторном запуске пароль и блокировка администратора сохраняются")
    void keepsAdminOnRestart() {
        var environment = new MockEnvironment().withProperty("SHOP_ADMIN_PASSWORD", "test-first-password");
        var passwords = new BCryptPasswordEncoder(4);
        var users = new AdminUsers(administrators, passwords, environment);
        users.run(null);
        var first = users.loadUserByUsername("admin");
        assertThat(first.isEnabled()).isTrue();
        assertThat(passwords.matches("test-first-password", first.getPassword())).isTrue();
        writeDb(() -> entities.createNativeQuery("UPDATE admin_users SET enabled=false WHERE username='admin'").executeUpdate());
        environment.setProperty("SHOP_ADMIN_PASSWORD", "test-next-password");
        users.run(null);
        var restarted = users.loadUserByUsername("admin");
        assertThat(restarted.isEnabled()).isFalse();
        assertThat(restarted.getPassword()).isEqualTo(first.getPassword());
    }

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
     * STORE-API-DB-001. Component-Integration (PostgreSQL в контейнере). Покупатель открывает новую корзину.
     * Ищем её в базе по номеру из ответа и запрашиваем ещё раз через API. Даже если сервис вызвал сохранение и
     * выдал номер, после отката транзакции покупатель не найдёт свою корзину.
     */
    @Test @DisplayName("STORE-API-DB-001: Новая корзина пуста, открыта и имеет версию 0")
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
     * STORE-API-DB-002. Component-Integration (PostgreSQL в контейнере). В корзине два куска мыла по 120 ₽.
     * Запрашиваем корзину и ждём одну строку на 240 ₽. В базе количество и цена хранятся в разных таблицах.
     * Заглушка с готовой строкой скроет ошибку в запросе, из-за которой товар исчезнет из корзины.
     */
    @Test @DisplayName("STORE-API-DB-002: Две единицы по 120 ₽ дают сумму корзины 240 ₽")
    void readsPreparedCart() throws Exception {
        insertCart(); insertLine(2);
        Cart cart = read(mvc.perform(get(cartPath())).andExpect(status().isOk()).andReturn(), Cart.class);
        assertThat(cart.storeId()).isEqualTo(storeId); assertThat(cart.cartId()).isEqualTo(cartId);
        assertThat(cart.version()).isZero(); assertThat(cart.state()).isEqualTo("OPEN");
        assertThat(cart.items()).containsExactly(new CartLine(stockId,productId,"Мыло",2,"120.00","240.00"));
        assertThat(cart.totalAmount()).isEqualTo("240.00"); assertThat(cart.currency()).isEqualTo("RUB"); assertThat(cart.submissionId()).isNull();
    }

    /**
     * STORE-API-DB-003. Component-Integration (PostgreSQL в контейнере). Покупатель кладёт в корзину три куска
     * мыла из десяти. В базе проверяем количество 3, версию корзины 1 и остаток 10. По вызову сохранения
     * корзины не узнать, зарезервировал ли магазин мыло по ошибке. Тогда в продаже осталось бы семь кусков.
     */
    @Test @DisplayName("STORE-API-DB-003: В корзине три единицы, в продаже остаются все десять")
    void updatesLine() throws Exception {
        insertCart();
        Cart cart = read(mvc.perform(put(cartPath()+"/items/"+stockId).contentType("application/json").content(mapper.writeValueAsString(new PutItem(3,0)))).andExpect(status().isOk()).andReturn(),Cart.class);
        assertThat(cart.version()).isEqualTo(1); assertThat(cart.totalAmount()).isEqualTo("360.00");
        assertThat(readDb(() -> items.findById(new CartItemId(cartId, stockId)).orElseThrow().getQuantity())).isEqualTo(3);
        assertThat(cartVersion()).isEqualTo(1); assertThat(stockQuantity()).isEqualTo(10);
    }

    /**
     * STORE-API-DB-004. Component-Integration (PostgreSQL в контейнере). Покупатель убирает из корзины
     * последний товар. Проверяем, что в таблице не осталось позиций, версия выросла на единицу, а остаток не
     * изменился. Заглушка подтвердит вызов удаления, даже если запрос в базе не удалит ни одной строки.
     */
    @Test @DisplayName("STORE-API-DB-004: После удаления товара корзина пуста, её версия выросла на единицу")
    void deletesLine() throws Exception {
        insertCart(); insertLine(2);
        Cart cart = read(mvc.perform(delete(cartPath()+"/items/"+stockId).param("expectedCartVersion","0")).andExpect(status().isOk()).andReturn(),Cart.class);
        assertThat(cart.items()).isEmpty(); assertThat(cart.version()).isEqualTo(1); assertThat(cart.totalAmount()).isEqualTo("0.00");
        assertThat(lineCount()).isZero(); assertThat(cartVersion()).isEqualTo(1); assertThat(stockQuantity()).isEqualTo(10);
    }

    /**
     * STORE-API-DB-005. Component-Integration (PostgreSQL в контейнере). Покупатель запрашивает корзину по
     * неизвестному номеру. Ждём 404 и ищем этот номер в таблице корзин. Заглушка с ответом «не найдено» не
     * покажет, что при поиске репозиторий по ошибке создал пустую корзину.
     */
    @Test @DisplayName("STORE-API-DB-005: Запрос по неизвестному номеру не создаёт корзину")
    void rejectsMissingCart() throws Exception {
        mvc.perform(get(cartPath())).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(readDb(() -> carts.existsById(cartId) ? 1 : 0)).isZero();
    }

    /**
     * STORE-API-DB-006. Component-Integration (PostgreSQL в контейнере). Покупатель пытается положить два
     * куска мыла в несуществующую корзину. Ждём 404. В базе не должно быть новых позиций, все десять кусков
     * остаются в продаже. Если до отказа магазин успел уменьшить остаток, по коду ошибки этого не заметить.
     */
    @Test @DisplayName("STORE-API-DB-006: В несуществующую корзину нельзя добавить товар")
    void rejectsMissingUpdate() throws Exception {
        mvc.perform(put(cartPath()+"/items/"+stockId).contentType("application/json").content(mapper.writeValueAsString(new PutItem(2,0)))).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(lineCount()).isZero(); assertThat(stockQuantity()).isEqualTo(10);
    }

    /**
     * STORE-API-DB-007. Component-Integration (PostgreSQL в контейнере). Покупатель удаляет товар из пустой
     * корзины. После ответа 404 в базе должна остаться версия 0. Вызов удаления сам по себе не покажет, что
     * версия выросла, хотя ничего не удалили. Следующая правка покупателя тогда не пройдёт.
     */
    @Test @DisplayName("STORE-API-DB-007: Попытка убрать товар из пустой корзины не меняет её версию")
    void rejectsMissingDelete() throws Exception {
        insertCart();
        mvc.perform(delete(cartPath()+"/items/"+stockId).param("expectedCartVersion","0")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(lineCount()).isZero(); assertThat(cartVersion()).isZero();
    }

    /**
     * STORE-API-DB-008. Component-Integration (PostgreSQL в контейнере). Покупатель указал нулевое количество.
     * После отказа 400 корзина должна остаться пустой, версия равна 0, все десять единиц в продаже. Отдельная
     * проверка числа не выявит, что магазин успел сохранить новую версию до отказа.
     */
    @Test @DisplayName("STORE-API-DB-008: При нулевом количестве магазин оставляет корзину и остаток без изменений")
    void rejectsInvalidQuantity() throws Exception {
        insertCart();
        mvc.perform(put(cartPath()+"/items/"+stockId).contentType("application/json").content(mapper.writeValueAsString(new PutItem(0,0)))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(lineCount()).isZero(); assertThat(cartVersion()).isZero(); assertThat(stockQuantity()).isEqualTo(10);
    }

    /**
     * STORE-API-DB-009. Component-Integration (PostgreSQL в контейнере). В корзине версии 1 два куска мыла. Со
     * старой страницы покупатель просит три и передаёт версию 0. После ответа 409 читаем из базы количество и
     * версию. Если изменение сохранилось раньше проверки версии, увидим три куска вместо двух, хотя покупателю
     * отказали.
     */
    @Test @DisplayName("STORE-API-DB-009: Запрос со старой версией не меняет количество товара")
    void rejectsStaleVersion() throws Exception {
        insertCart(); insertLine(2); writeDb(() -> carts.findById(cartId).orElseThrow().setVersion(1));
        mvc.perform(put(cartPath()+"/items/"+stockId).contentType("application/json").content(mapper.writeValueAsString(new PutItem(3,0)))).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CART_VERSION_CONFLICT"));
        assertThat(cartVersion()).isEqualTo(1);
        assertThat(readDb(() -> items.findById(new CartItemId(cartId, stockId)).orElseThrow().getQuantity())).isEqualTo(2);
    }

    /**
     * STORE-API-DB-010. Component-Integration (PostgreSQL в контейнере). В базе меняем количество с двух
     * кусков мыла на три и повышаем версию корзины до 1. Через API ждём сумму 360 ₽. Если магазин читает
     * старые данные, покупатель увидит 240 ₽. Заглушка с тремя кусками мыла скроет ошибку чтения.
     */
    @Test @DisplayName("STORE-API-DB-010: После изменения количества в базе корзина стоит 360 ₽ вместо 240 ₽")
    void readsDirectlyUpdatedLine() throws Exception {
        insertCart(); insertLine(2);
        writeDb(() -> items.findById(new CartItemId(cartId, stockId)).orElseThrow().setQuantity(3)); writeDb(() -> carts.findById(cartId).orElseThrow().setVersion(1));
        Cart cart = read(mvc.perform(get(cartPath())).andExpect(status().isOk()).andReturn(),Cart.class);
        assertThat(cart.version()).isEqualTo(1); assertThat(cart.items()).containsExactly(new CartLine(stockId,productId,"Мыло",3,"120.00","360.00"));
        assertThat(cart.totalAmount()).isEqualTo("360.00");
    }

    /**
     * STORE-API-DB-011. Component-Integration (PostgreSQL в контейнере). Удаляем в базе строку корзины с двумя
     * кусками мыла по 120 ₽. Запрашиваем корзину через API и ждём пустой список и 0 ₽. С готовым пустым
     * списком не заметим, если магазин по-прежнему читает удалённую позицию и показывает 240 ₽.
     */
    @Test @DisplayName("STORE-API-DB-011: После удаления последней позиции из базы корзина пуста и стоит 0 ₽")
    void readsDirectlyDeletedLine() throws Exception {
        insertCart(); insertLine(2); writeDb(() -> items.deleteById(new CartItemId(cartId, stockId)));
        Cart cart = read(mvc.perform(get(cartPath())).andExpect(status().isOk()).andReturn(),Cart.class);
        assertThat(cart.items()).isEmpty(); assertThat(cart.totalAmount()).isEqualTo("0.00");
    }

    /**
     * STORE-API-DB-012. Component-Integration (PostgreSQL в контейнере). Записываем в базу десять кусков мыла
     * по 120 ₽. В каталоге сверяем оба идентификатора, название, цену и остаток. Если при чтении из таблицы
     * перепутать код товара и номер позиции в магазине, заглушка с готовой карточкой скроет подмену.
     */
    @Test @DisplayName("STORE-API-DB-012: В каталоге десять кусков мыла по 120 ₽")
    void readsPreparedCatalog() throws Exception {
        Catalog catalog = read(mvc.perform(get("/stores/"+storeId+"/catalog")).andExpect(status().isOk()).andReturn(),Catalog.class);
        assertThat(catalog.storeId()).isEqualTo(storeId);
        assertThat(catalog.items()).containsExactly(new Stock(stockId,productId,ProductType.NON_FOOD,"Мыло","Описание","120.00","RUB",10));
    }

    /**
     * STORE-API-DB-013. Component-Integration (PostgreSQL в контейнере). Покупатель оформил покупку трёх кусков
     * мыла по 120 ₽. После ответа 202 проверяем, что корзина закрыта, в продаже осталось семь единиц, а в базе
     * есть и списание, и заявка, и сообщение на 360 ₽. Сам ответ не гарантирует, что запись в очередь прошла.
     */
    @Test @DisplayName("STORE-API-DB-013: После покупки в базе есть заявка, одно списание и сообщение на 360 ₽")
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
     * STORE-API-DB-014. Component-Integration (PostgreSQL в контейнере). Покупатель повторил оформление трёх
     * единиц с тем же ключом. В базе ждём одну заявку, одно списание, одно сообщение и семь единиц в продаже.
     * По одинаковым номерам заявок в ответах можно пропустить двойное списание, при котором осталось бы
     * четыре.
     */
    @Test @DisplayName("STORE-API-DB-014: При повторе магазин возвращает прежнюю заявку и не списывает товар ещё раз")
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
     * STORE-API-DB-015. Component-Integration (PostgreSQL в контейнере). Товар есть только в Москве.
     * Запрашиваем список магазинов и пустой каталог Петербурга. Если запрос к базе выбирает магазины только с
     * остатками, Петербург пропадёт из списка. Заглушка, которая всегда возвращает оба магазина, этого не
     * покажет.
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
     * STORE-JPA-012. Component-Integration (PostgreSQL в контейнере). Пробуем через JPA удалить петербургский
     * магазин, в котором ещё нет товаров. Ждём от триггера код 23514. Заглушка не покажет, если миграция не
     * установила триггер. С товарами запретить удаление мог бы и внешний ключ. После отката проверяем оба
     * магазина.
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
     * STORE-JPA-001. Component-Integration (PostgreSQL в контейнере). К десяти единицам добавляем две по 240 ₽
     * из поставки № 3 и три по 120 ₽ из опоздавшей № 2. Повторяем № 3 с прежним и новым eventId. В базе ждём
     * 15 единиц по 240 ₽ и два движения. Поиск только по eventId даст 17 единиц. Заглушка, которая заранее
     * пометит оба повтора, скроет ошибку.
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
     * STORE-JPA-011. Component-Integration (PostgreSQL в контейнере). Магазин впервые принимает четыре
     * упаковки сока по 60 ₽. Сверяем приход, остаток и движение. Вызовы сохранения могут идти в верном
     * порядке, а Hibernate отправит записи иначе. Если остаток попадёт в PostgreSQL раньше прихода, база
     * отклонит его по внешнему ключу.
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
     * STORE-JPA-002. Component-Integration (PostgreSQL в контейнере). Дважды передаём обработчику пустой
     * JSON-объект из одной позиции Kafka. Декодер оба раза отклонит сообщение. В PostgreSQL проверяем, что
     * повтор с теми же топиком, разделом и смещением не вызвал ошибку уникальности и в журнале осталась одна
     * запись.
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
     * STORE-JPA-003. Component-Integration (PostgreSQL в контейнере). В корзине 11 единиц, осталось 10. После
     * отказа в базе должно остаться 10 единиц и ни одной заявки, записи о списании или сообщения. Если заявка
     * успела сохраниться отдельно до проверки остатка, проверка кода ошибки этого не заметит.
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
     * STORE-JPA-004. Component-Integration (PostgreSQL в контейнере). При оформлении дважды записываем один
     * расход. PostgreSQL отклоняет вторую запись из-за ограничения UNIQUE. После отката корзина снова открыта,
     * все десять единиц в продаже. По вызовам репозитория не узнать, отменились ли записи, которые Hibernate
     * уже отправил в базу.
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
     * STORE-JPA-005. Component-Integration (PostgreSQL в контейнере). Два покупателя хотят купить последний
     * кусок мыла. Блокируем строку остатка, пока оба запроса не встанут в очередь. После снятия блокировки
     * ждём одну заявку, один отказ и одно списание. Если заглушка заранее вернёт второму покупателю ноль,
     * можно пропустить двойную продажу, когда оба запроса одновременно читают остаток 1.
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
     * STORE-JPA-006. Component-Integration (PostgreSQL в контейнере). Два запроса на покупку трёх единиц с
     * одним ключом ждут снятия блокировки корзины. Оба должны вернуть одну заявку. Заглушка с готовой заявкой
     * скроет двойное списание, когда оба запроса поступили одновременно. В базе тогда останется четыре единицы
     * вместо семи.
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
     * STORE-JPA-007. Component-Integration (PostgreSQL в контейнере). Один отправитель держит блокировку
     * сообщения о покупке. Второй должен пропустить его, пока первая транзакция не завершится. Без SKIP LOCKED
     * второй запрос стал бы ждать освобождения строки. Заглушка с пустым ответом скроет это ожидание.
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
     * STORE-JPA-008. Component-Integration (PostgreSQL в контейнере). Срок первой попытки отправки истёк.
     * Сообщение получил второй отправитель. Только его подтверждение должно сменить PENDING на PUBLISHED. Если
     * в запросе обновления забыть проверку leaseToken, сработает и запоздалый ответ первого. По вызову
     * репозитория этого не видно.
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
     * STORE-JPA-009. Component-Integration (PostgreSQL в контейнере). Имитируем неудачную отправку. В базе
     * проверяем отсрочку на секунду, затем переносим время повтора на текущий момент. Должно стать доступно то
     * же сообщение, списание осталось одно. Проверка расчёта задержки пропустит запрос, который выдаёт
     * сообщение раньше срока.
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
     * STORE-JPA-010. Component-Integration (PostgreSQL в контейнере). Два покупателя отправили разные заявки с
     * одним ключом. Второй запрос ждёт записи первой заявки. После ошибки 23505 магазин должен найти её в
     * новой транзакции и вернуть IDEMPOTENCY_KEY_REUSED. Заглушка разрешила бы поиск даже в транзакции,
     * которую PostgreSQL уже прервал.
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
     * К3. Component-Integration (PostgreSQL в контейнере). К десяти единицам добавили три. Под тем же номером
     * поставки пришло сообщение уже о семи единицах. Ждём запись о конфликте, одно движение и остаток 13.
     * Сравнение содержимого двух сообщений не покажет, если магазин успел прибавить ещё семь до отказа.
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
     * Р2. Component-Integration (PostgreSQL в контейнере). В магазине пять кусков мыла. Два покупателя кладут
     * в свои корзины по пять. Первый пробует взять шесть и получает отказ. В базе у каждого по пять, в продаже
     * все пять. Если заглушка всегда возвращает пять, не заметим, что при добавлении в первую корзину магазин
     * зарезервировал товар.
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
     * Р4. Component-Integration (PostgreSQL в контейнере). Покупатель одновременно отправил две правки корзины
     * версии 0. В одной указал две единицы, в другой четыре. Оба запроса ждут снятия блокировки. В базе должна
     * остаться версия 1 с количеством из принятого запроса. При вызовах по очереди не заметим, что без
     * блокировки одна правка может затереть другую.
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
     * О2. Component-Integration (PostgreSQL в контейнере). В корзине мыло и рис. Другой покупатель забирает
     * весь рис. После отказа проверяем в базе оба остатка и единственное списание за рис. Если мыло списали в
     * отдельной транзакции, останется семь кусков вместо десяти. По одному отказу из-за нехватки риса этого не
     * узнать.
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
     * О4. Component-Integration (PostgreSQL в контейнере). Покупатель берёт три единицы из десяти. В тестовой
     * базе запрещаем запись в store_outbox. После отказа ждём все десять единиц и открытую корзину без заявки.
     * Заглушка может сообщить об ошибке, но не покажет, что отдельная транзакция уже сохранила списание и в
     * продаже осталось семь.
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
     * О5. Component-Integration (PostgreSQL в контейнере). Покупатель оформляет корзину версии 1 со старой
     * страницы, где ещё версия 0. После отказа 409 в базе должны остаться версия 1 и все десять единиц.
     * Проверка только номера версии пропустит заявку, списание или сообщение, если их записали до отказа.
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
     * Д2. Component-Integration (PostgreSQL в контейнере). После покупки меняем только версию или только ключ.
     * Ждём IDEMPOTENCY_KEY_REUSED в первом случае и CART_ALREADY_SUBMITTED во втором. В базе должны остаться
     * исходная заявка и одно списание. Если искать покупку сразу по ключу и версии, магазин пропустит повтор
     * ключа. Заглушка с готовой заявкой скроет эту ошибку.
     *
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
     * К5. Component-Integration (PostgreSQL в контейнере). В Петербурге запрашиваем московскую корзину, её
     * заявку и пробуем добавить московский товар в местную корзину. Ждём три отказа 404 и сверяем данные обоих
     * магазинов. Заглушка с ответом «не найдено» скроет запрос без кода магазина, который выдаст чужие данные
     * по UUID.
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
     * Д4. Component-Integration (PostgreSQL в контейнере). У покупок в Москве и Петербурге совпал ключ. Ждём
     * два номера заявки и остатки семь и три. Заглушка может принять обе покупки, даже если в ограничении
     * UNIQUE забыли код магазина. Тогда PostgreSQL отклонит вторую покупку как повтор первой.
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
