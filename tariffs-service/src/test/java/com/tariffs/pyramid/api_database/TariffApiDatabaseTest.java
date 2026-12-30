package com.tariffs.pyramid.api_database;

import com.tariffs.dto.RuleRequest;
import com.tariffs.dto.RulesResponse;
import com.tariffs.model.ProductType;
import com.tariffs.model.Rule;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.context.web.WebAppConfiguration;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Stream;
import static com.tariffs.model.ProductType.DRINKS_AND_ALCOHOL;
import static com.tariffs.model.ProductType.DRY_FOOD;
import static com.tariffs.model.ProductType.FROZEN_FOOD;
import static com.tariffs.model.ProductType.NON_FOOD;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Создаём, меняем и удаляем тарифы через API, затем сверяем ответы с записями в PostgreSQL. Отдельно
 * проверяем, как SQL выбирает ставку по городу, категории и цене. MockMvc передаёт запросы контроллерам без
 * сетевого порта. Базу в контейнере готовят те же миграции, что и в приложении.
 */
@Tag("component-integration") @Testcontainers @WebAppConfiguration @SpringJUnitConfig(TariffApiDatabaseConfig.class)
class TariffApiDatabaseTest {
    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
    @Autowired private WebApplicationContext context;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private ObjectMapper mapper;
    private MockMvc mvc;
    private String cityId;

    /**
     * Назначает отдельный город для данных теста и собирает MockMvc на Spring-контексте с контроллерами,
     * проверкой полей и обработкой ошибок.
     */
    @BeforeEach void prepare() { cityId="T-"+UUID.randomUUID(); mvc=MockMvcBuilders.webAppContextSetup(context).build(); }
    /**
     * Удаляет только правила города текущего теста. Начальные данные миграций сохраняются.
     */
    @AfterEach void cleanup() { jdbc.update("DELETE FROM tariff_rules WHERE city_id=?",cityId); }

    /**
     * Component-Integration (PostgreSQL в контейнере). После миграций сверяем ставки и версии для всех
     * категорий в Москве и Петербурге. В Москве для NON_FOOD за 499,99 ₽ наценка 20%, за 500 ₽ уже 25%. Если
     * SQL включит 500 ₽ в оба диапазона, получим конфликт. Заглушка с готовой ставкой 25% скроет ошибку на
     * границе.
     *
     * @param type категория товара
     * @param price закупочная цена, по которой сервис выбирает диапазон
     * @param moscowRate ожидаемая доля наценки в Москве
     * @param spbRate ожидаемая доля наценки в Санкт-Петербурге
     */
    @ParameterizedTest(name = "Наценка {0} при цене {1} в Москве и Санкт-Петербурге")
    @MethodSource("cityRates")
    void quotesCityRates(ProductType type, String price, String moscowRate, String spbRate) throws Exception {
        int version = type == DRY_FOOD ? 2 : 1;
        mvc.perform(get("/tariffs/quote")
                        .param("cityId", "MOSCOW").param("productType", type.name())
                        .param("currency", "RUB").param("purchasePrice", price))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markupRate").value(moscowRate))
                .andExpect(jsonPath("$.tariffVersion").value(version));
        mvc.perform(get("/tariffs/quote")
                        .param("cityId", "SPB").param("productType", type.name())
                        .param("currency", "RUB").param("purchasePrice", price))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markupRate").value(spbRate))
                .andExpect(jsonPath("$.tariffVersion").value(version));
    }

    /**
     * Задаёт ожидаемые значения независимо от миграций и запросов сервиса.
     *
     * @return категория, закупочная цена и ставки для Москвы и Санкт-Петербурга
     */
    private static Stream<Arguments> cityRates() {
        return Stream.of(
                Arguments.of(DRY_FOOD, "0.01", "0.01", "0.02"),
                Arguments.of(DRY_FOOD, "100.00", "0.03", "0.04"),
                Arguments.of(DRY_FOOD, "300.00", "0.05", "0.06"),
                Arguments.of(DRY_FOOD, "500.00", "0.10", "0.11"),
                Arguments.of(FROZEN_FOOD, "0.01", "0.08", "0.09"),
                Arguments.of(FROZEN_FOOD, "100.00", "0.10", "0.11"),
                Arguments.of(FROZEN_FOOD, "300.00", "0.12", "0.13"),
                Arguments.of(FROZEN_FOOD, "500.00", "0.15", "0.16"),
                Arguments.of(DRINKS_AND_ALCOHOL, "0.01", "0.12", "0.13"),
                Arguments.of(DRINKS_AND_ALCOHOL, "100.00", "0.15", "0.16"),
                Arguments.of(DRINKS_AND_ALCOHOL, "300.00", "0.18", "0.19"),
                Arguments.of(DRINKS_AND_ALCOHOL, "500.00", "0.22", "0.23"),
                Arguments.of(NON_FOOD, "0.01", "0.20", "0.21"),
                Arguments.of(NON_FOOD, "499.99", "0.20", "0.21"),
                Arguments.of(NON_FOOD, "500.00", "0.25", "0.26"),
                Arguments.of(NON_FOOD, "500.01", "0.25", "0.26"),
                Arguments.of(NON_FOOD, "1000.00", "0.30", "0.31"));
    }

    /**
     * Component-Integration (PostgreSQL в контейнере). Меняем наценку с 20% на 30% через API, затем на 40%
     * прямо в таблице. Один запрос повторяем после каждого изменения, после удаления ждём 404. Если менять
     * ставку только через API, можно пропустить устаревшие данные в кеше. При прямой правке вместо 40% получим
     * 30%.
     */
    @Test
    @DisplayName("Запрос наценки учитывает изменение и удаление правила")
    void quotesCurrentRuleOnEveryRequest() throws Exception {
        UUID id = insertRule();
        var quote = get("/tariffs/quote")
                .param("cityId", cityId).param("productType", NON_FOOD.name())
                .param("currency", "RUB").param("purchasePrice", "100.00");

        mvc.perform(quote).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.tariffRuleId").value(id.toString()))
                .andExpect(jsonPath("$.tariffVersion").value(1))
                .andExpect(jsonPath("$.markupRate").value("0.20"));

        var replacement = new RuleRequest(NON_FOOD, cityId, "RUB", "0.00", "500.00", "0.30");
        mvc.perform(put("/tariffs/rules/{id}", id).contentType("application/json")
                        .content(mapper.writeValueAsBytes(replacement)))
                .andExpect(status().isOk());
        mvc.perform(quote).andExpect(status().isOk())
                .andExpect(jsonPath("$.tariffRuleId").value(id.toString()))
                .andExpect(jsonPath("$.tariffVersion").value(2))
                .andExpect(jsonPath("$.markupRate").value("0.30"));

        jdbc.update("UPDATE tariff_rules SET markup_rate=0.40, version=3 WHERE tariff_rule_id=?", id);
        mvc.perform(quote).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.tariffRuleId").value(id.toString()))
                .andExpect(jsonPath("$.tariffVersion").value(3))
                .andExpect(jsonPath("$.markupRate").value("0.40"));

        mvc.perform(delete("/tariffs/rules/{id}", id)).andExpect(status().isNoContent());
        mvc.perform(quote).andExpect(status().isNotFound())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("TARIFF_NOT_FOUND"));
    }

    /**
     * Н2. Component-Integration (PostgreSQL в контейнере). Для одной категории товаров в одном городе задаём
     * наценку 20% от 0 до 500 ₽ и 30% от 50 до 150 ₽. При закупке за 100 ₽ SQL должен найти обе строки, а API
     * вернуть 409. Если заменить LIMIT 2 на LIMIT 1, сервис вернёт 200 и одну ставку. Заглушка с двумя
     * строками этого не заметит.
     */
    @Test
    void detectsOverlappingRangesInDatabase() throws Exception {
        insertRule();
        var overlap = new RuleRequest(NON_FOOD, cityId, "RUB", "50.00", "150.00", "0.30");
        mvc.perform(post("/tariffs/rules").contentType("application/json").content(mapper.writeValueAsBytes(overlap)))
                .andExpect(status().isCreated());

        mvc.perform(get("/tariffs/quote").param("cityId", cityId).param("productType", NON_FOOD.name())
                        .param("currency", "RUB").param("purchasePrice", "100.00"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TARIFF_AMBIGUOUS"));
    }

    /**
     * TAR-CRUD-001-API-DB. Component-Integration (PostgreSQL в контейнере). Создаём правило со ставкой 20% для
     * цен от 0 до 500 ₽. По UUID из ответа 201 читаем запись через SQL и API. По вызову репозитория не узнать,
     * сохранил ли запрос верхнюю границу. Если 500 ₽ потерялись, наценка будет действовать и для более дорогих
     * товаров.
     */
    @Test @DisplayName("TAR-CRUD-001-API-DB: Новое правило сохраняется с версией 1 и ставкой 20%")
    void createsRule() throws Exception {
        RuleRequest request=input();
        var response=mvc.perform(post("/tariffs/rules").contentType("application/json").content(mapper.writeValueAsString(request))).andExpect(status().isCreated()).andReturn();
        Rule actual=read(response,Rule.class); UUID id=actual.tariffRuleId();
        assertThat(actual).isEqualTo(new Rule(id,1,NON_FOOD,cityId,"RUB","0.00","500.00","0.20"));
        assertThat(read(mvc.perform(get("/tariffs/rules/" + id)).andExpect(status().isOk()).andReturn(), Rule.class))
                .isEqualTo(actual);
        assertThat(response.getResponse().getHeader("Location")).isEqualTo("/tariffs/rules/"+id);
        assertThat(stored(id)).containsExactly(new PersistedTariffRule(id,1,NON_FOOD,cityId,"RUB",new BigDecimal("0.00"),new BigDecimal("500.00"),new BigDecimal("0.200000")));
    }

    /**
     * TAR-CRUD-002-API-DB. Component-Integration (PostgreSQL в контейнере). Записываем правило версии 1 прямо
     * в таблицу и запрашиваем его по UUID. Сверяем все восемь полей ответа. Если при чтении перепутали столбцы
     * нижней и верхней границ, вместо диапазона от 0 до 500 ₽ получим обратный. С готовым объектом правила
     * ошибку пропустим.
     */
    @Test @DisplayName("TAR-CRUD-002-API-DB: По номеру тарифа магазин получает те же условия, что записаны в базе")
    void readsRule() throws Exception {
        UUID id=insertRule();
        Rule actual=read(mvc.perform(get("/tariffs/rules/"+id)).andExpect(status().isOk()).andReturn(),Rule.class);
        assertThat(actual).isEqualTo(new Rule(id,1,NON_FOOD,cityId,"RUB","0.00","500.00","0.20"));
    }

    /**
     * TAR-CRUD-003-API-DB. Component-Integration (PostgreSQL в контейнере). Меняем категорию и ставку, задаём
     * нижнюю границу 5 ₽ и снимаем верхнюю. По прежнему UUID ждём версию 2 и NULL вместо 500 ₽. Сервис мог
     * передать в репозиторий пустую границу, а SQL пропустить обновление столбца. Тогда на товары дороже 500 ₽
     * тариф по-прежнему не действует.
     */
    @Test @DisplayName("TAR-CRUD-003-API-DB: Новая версия тарифа сохраняется без верхней границы цены")
    void replacesRule() throws Exception {
        UUID id=insertRule(); RuleRequest replacement=new RuleRequest(DRY_FOOD,cityId,"RUB","5.00",null,"0.30");
        Rule actual=read(mvc.perform(put("/tariffs/rules/"+id).contentType("application/json").content(mapper.writeValueAsString(replacement))).andExpect(status().isOk()).andReturn(),Rule.class);
        assertThat(actual).isEqualTo(new Rule(id,2,DRY_FOOD,cityId,"RUB","5.00",null,"0.30"));
        assertThat(read(mvc.perform(get("/tariffs/rules/" + id)).andExpect(status().isOk()).andReturn(), Rule.class))
                .isEqualTo(actual);
        assertThat(stored(id)).containsExactly(new PersistedTariffRule(id,2,DRY_FOOD,cityId,"RUB",new BigDecimal("5.00"),null,new BigDecimal("0.300000")));
    }

    /**
     * TAR-CRUD-004-API-DB. Component-Integration (PostgreSQL в контейнере). Удаляем тариф и запрашиваем его
     * повторно. Ждём ответы 204 и 404, затем ищем UUID в таблице. Заглушка сообщит об успешном удалении, даже
     * если реальный DELETE не удалил строку и тариф всё ещё хранится в базе.
     */
    @Test @DisplayName("TAR-CRUD-004-API-DB: После удаления тарифа в базе нет записи, а API возвращает 404")
    void deletesRule() throws Exception {
        UUID id=insertRule();
        mvc.perform(delete("/tariffs/rules/"+id)).andExpect(status().isNoContent()); assertThat(stored(id)).isEmpty();
        mvc.perform(get("/tariffs/rules/"+id)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    /**
     * TAR-CRUD-006-API-DB. Component-Integration (PostgreSQL в контейнере). Пытаемся изменить тариф по
     * неизвестному UUID. После отказа 404 проверяем в таблице, что новый тариф не появился, а соседний не
     * изменился. Если заглушка сразу ответит «не найдено», мы пропустим ошибку поиска, при которой сервис
     * заменит чужое правило.
     */
    @Test @DisplayName("TAR-CRUD-006-API-DB: Попытка заменить неизвестное правило не меняет другие тарифы")
    void rejectsMissingUpdate() throws Exception {
        UUID neighbor = insertRule();
        var before = stored(neighbor);
        UUID id=UUID.randomUUID(); assertThat(stored(id)).isEmpty();
        RuleRequest replacement=new RuleRequest(DRY_FOOD,cityId,"RUB","5.00",null,"0.30");
        mvc.perform(put("/tariffs/rules/"+id).contentType("application/json").content(mapper.writeValueAsString(replacement))).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(stored(id)).isEmpty();
        assertThat(stored(neighbor)).isEqualTo(before);
    }

    /**
     * TAR-CRUD-007-API-DB. Component-Integration (PostgreSQL в контейнере). Удаляем тариф по неизвестному
     * UUID. После ответа 404 сверяем в базе все поля соседнего правила. Заглушка, которая сообщает о нуле
     * удалённых строк, не обнаружит ошибку в условии DELETE. Из-за неё можно удалить чужой тариф.
     */
    @Test @DisplayName("TAR-CRUD-007-API-DB: При удалении по неизвестному номеру остальные тарифы сохраняются")
    void rejectsMissingDelete() throws Exception {
        UUID neighbor = insertRule();
        var before = stored(neighbor);
        UUID id=UUID.randomUUID(); assertThat(stored(id)).isEmpty();
        mvc.perform(delete("/tariffs/rules/"+id)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(stored(id)).isEmpty();
        assertThat(stored(neighbor)).isEqualTo(before);
    }

    /**
     * TAR-CRUD-009-API-DB. Component-Integration (PostgreSQL в контейнере). При замене тарифа задаём обе
     * границы по 100 ₽. После отказа читаем правило через SQL и API. Ждём прежний диапазон от 0 до 500 ₽ и
     * версию 1. Проверка самих границ не выявит, что при неудачном изменении в базе выросла версия.
     */
    @Test @DisplayName("TAR-CRUD-009-API-DB: После отказа у тарифа остаются прежние условия и версия")
    void rejectsInvalidUpdate() throws Exception {
        UUID id=insertRule(); RuleRequest invalid=new RuleRequest(NON_FOOD,cityId,"RUB","100.00","100.00","0.20");
        mvc.perform(put("/tariffs/rules/"+id).contentType("application/json").content(mapper.writeValueAsString(invalid))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(stored(id)).containsExactly(new PersistedTariffRule(id,1,NON_FOOD,cityId,"RUB",new BigDecimal("0.00"),new BigDecimal("500.00"),new BigDecimal("0.200000")));
        assertThat(read(mvc.perform(get("/tariffs/rules/"+id)).andExpect(status().isOk()).andReturn(),Rule.class)).isEqualTo(new Rule(id,1,NON_FOOD,cityId,"RUB","0.00","500.00","0.20"));
    }

    /**
     * TAR-CRUD-010-API-DB. Component-Integration (PostgreSQL в контейнере). Меняем категорию, границы и
     * наценку прямо в таблице. По тому же UUID ждём от API версию 2 со ставкой 30%. Если запрос читает старые
     * данные, увидим версию 1. Заглушка с новой ставкой скроет ошибку чтения.
     */
    @Test @DisplayName("TAR-CRUD-010-API-DB: После изменения в базе API возвращает ставку 30% и версию 2")
    void readsDirectUpdate() throws Exception {
        UUID id=insertRule();
        jdbc.update("UPDATE tariff_rules SET version=2,product_type=?,lower_bound=5.00,upper_bound=NULL,markup_rate=0.30 WHERE tariff_rule_id=?",DRY_FOOD.name(),id);
        assertThat(read(mvc.perform(get("/tariffs/rules/"+id)).andExpect(status().isOk()).andReturn(),Rule.class)).isEqualTo(new Rule(id,2,DRY_FOOD,cityId,"RUB","5.00",null,"0.30"));
    }

    /**
     * TAR-CRUD-011-API-DB. Component-Integration (PostgreSQL в контейнере). Удаляем тариф прямо из таблицы и
     * запрашиваем его по UUID. Ждём 404. Заглушка сразу вернёт пустой результат. Если же репозиторий
     * попытается прочитать первую строку пустой выборки, клиент получит ошибку сервера вместо 404.
     */
    @Test @DisplayName("TAR-CRUD-011-API-DB: После удаления правила из базы API возвращает 404")
    void readsDirectDelete() throws Exception {
        UUID id=insertRule(); jdbc.update("DELETE FROM tariff_rules WHERE tariff_rule_id=?",id);
        mvc.perform(get("/tariffs/rules/"+id)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    /**
     * TAR-CRUD-012-API-DB. Component-Integration (PostgreSQL в контейнере). Добавляем тариф для отдельного
     * города и запрашиваем общий список. Ждём для этого города ровно одно правило со всеми исходными полями.
     * Заглушка с готовым списком скроет ошибку в SQL, из-за которой новая строка пропала или попала в ответ
     * дважды.
     */
    @Test @DisplayName("TAR-CRUD-012-API-DB: В списке тарифов есть новое правило со всеми условиями")
    void listsPreparedRule() throws Exception {
        UUID id=insertRule();
        RulesResponse response=read(mvc.perform(get("/tariffs/rules")).andExpect(status().isOk()).andReturn(),RulesResponse.class);
        assertThat(response.items().stream().filter(rule -> rule.cityId().equals(cityId)).toList()).containsExactly(new Rule(id,1,NON_FOOD,cityId,"RUB","0.00","500.00","0.20"));
    }

    /**
     * Возвращает допустимые исходные условия правила для своего города, не записывая их в БД.
     *
     * @return допустимые исходные условия правила
     */
    private RuleRequest input() { return new RuleRequest(NON_FOOD,cityId,"RUB","0.00","500.00","0.20"); }
    /**
     * Сохраняет через SQL правило версии 1 с новым UUID и возвращает этот идентификатор.
     *
     * @return UUID подготовленного тарифного правила
     */
    private UUID insertRule() {
        UUID id=UUID.randomUUID();
        jdbc.update("INSERT INTO tariff_rules(tariff_rule_id,version,product_type,city_id,currency,lower_bound,upper_bound,markup_rate) VALUES(?,1,?,?,'RUB',0.00,500.00,0.20)",id,NON_FOOD.name(),cityId);
        return id;
    }
    /**
     * Читает все колонки правила напрямую из БД без репозитория сервиса. Пустой список означает отсутствие
     * строки.
     *
     * @param id UUID тарифного правила
     * @return строки правила из БД или пустой список, если UUID отсутствует
     */
    private List<PersistedTariffRule> stored(UUID id) {
        return jdbc.query("SELECT * FROM tariff_rules WHERE tariff_rule_id=?",(row,number) -> new PersistedTariffRule(
                row.getObject("tariff_rule_id",UUID.class),row.getLong("version"),ProductType.valueOf(row.getString("product_type")),row.getString("city_id"),
                row.getString("currency"),row.getBigDecimal("lower_bound"),row.getBigDecimal("upper_bound"),row.getBigDecimal("markup_rate")),id);
    }
    /**
     * Читает JSON-ответ в модель указанного типа. Проверки значений выполняет сам сценарий.
     *
     * @param <T> тип модели, которую нужно прочитать из JSON
     * @param result результат обработки запроса MockMvc с JSON-телом ответа
     * @param type Java-класс модели, в которую нужно прочитать JSON
     * @return объект указанного типа, прочитанный из JSON
     */
    private <T> T read(MvcResult result,Class<T> type) throws Exception { return mapper.readValue(result.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8),type); }
}
