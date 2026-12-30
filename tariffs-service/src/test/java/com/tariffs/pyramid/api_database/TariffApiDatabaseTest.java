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
 * Проверяет создание, чтение, замену и удаление правил через контроллеры TARIFFS и отдельный PostgreSQL в
 * контейнере. MockMvc обрабатывает запросы без сетевого HTTP-сервера; схема создаётся миграциями сервиса.
 * Подготовка SQL сохраняется до запроса. Для расчёта наценки используется настоящий сервис выбора правила.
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
     * Запрашивает одну и ту же позицию в двух городах после применения миграций. Проверяет наценку
     * каждого ценового диапазона и версию правила, включая перенесённые правила бакалеи.
     * Component-Integration (PostgreSQL в контейнере). Запускаем миграции. Для NON_FOOD в Москве ждём 20% при
     * 499,99 ₽ и 25% при 500 ₽. Включим верхнюю границу в SQL и на 500 ₽ получим конфликт.
     *
     * @param type категория товара
     * @param price закупочная цена внутри первого диапазона или на нижней границе следующего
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
     * Для одной и той же позиции запрашивает наценку до и после изменения правила в PostgreSQL.
     * Следующий запрос должен увидеть новую ставку и версию, а после удаления правила вернуть 404.
     * Component-Integration (PostgreSQL в контейнере). После PUT меняем ставку с 30% на 40% прямо в таблице.
     * Если GET берёт ставку из кеша, который обновляет только PUT, он вернёт 30% вместо 40%.
     */
    @Test
    @DisplayName("При повторном запросе тарифа видны изменения и удаление правила")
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
     * Н2. Component-Integration (PostgreSQL в контейнере). Задаём 20% от 0 до 500 ₽ и 30% от 50 до 150 ₽. При 100 ₽
     * SQL должен вернуть обе строки, а API дать 409. Замена LIMIT 2 на LIMIT 1 даст 200. Заглушка с двумя строками
     * этого не заметит.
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
     * TAR-CRUD-001-API-DB. Отправляет POST с допустимыми условиями. Проверяет все поля созданного правила, его
     * адрес в {@code Location} и сохранённые колонки независимым SQL-запросом.
     * Component-Integration (PostgreSQL в контейнере). После POST читаем запись по выданному UUID. Ответ 201 может
     * повторить данные запроса, даже если в таблице потерялась граница 500 ₽.
     */
    @Test @DisplayName("TAR-CRUD-001-API-DB: создание сохраняет все колонки версии 1")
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
     * TAR-CRUD-002-API-DB. Через SQL сохраняет все восемь колонок правила. GET должен вернуть те же условия и
     * версию.
     * Component-Integration (PostgreSQL в контейнере). Заполняем все восемь колонок напрямую. Если при чтении
     * перепутаны границы 0 и 500 ₽, это видно в ответе GET.
     */
    @Test @DisplayName("TAR-CRUD-002-API-DB: подготовленная строка читается через контроллер")
    void readsRule() throws Exception {
        UUID id=insertRule();
        Rule actual=read(mvc.perform(get("/tariffs/rules/"+id)).andExpect(status().isOk()).andReturn(),Rule.class);
        assertThat(actual).isEqualTo(new Rule(id,1,NON_FOOD,cityId,"RUB","0.00","500.00","0.20"));
    }

    /**
     * TAR-CRUD-003-API-DB. Через PUT заменяет подготовленное правило, меняя тип товара, границы и наценку.
     * Проверяет ответ и сохранённые колонки; верхняя граница должна стать {@code null}.
     * Component-Integration (PostgreSQL в контейнере). Читаем строку после PUT. Проверяем, что прежняя граница 500
     * ₽ стала NULL, а версия выросла с 1 до 2 под тем же UUID.
     */
    @Test @DisplayName("TAR-CRUD-003-API-DB: замена фиксирует новые условия и версию 2")
    void replacesRule() throws Exception {
        UUID id=insertRule(); RuleRequest replacement=new RuleRequest(DRY_FOOD,cityId,"RUB","5.00",null,"0.30");
        Rule actual=read(mvc.perform(put("/tariffs/rules/"+id).contentType("application/json").content(mapper.writeValueAsString(replacement))).andExpect(status().isOk()).andReturn(),Rule.class);
        assertThat(actual).isEqualTo(new Rule(id,2,DRY_FOOD,cityId,"RUB","5.00",null,"0.30"));
        assertThat(read(mvc.perform(get("/tariffs/rules/" + id)).andExpect(status().isOk()).andReturn(), Rule.class))
                .isEqualTo(actual);
        assertThat(stored(id)).containsExactly(new PersistedTariffRule(id,2,DRY_FOOD,cityId,"RUB",new BigDecimal("5.00"),null,new BigDecimal("0.300000")));
    }

    /**
     * TAR-CRUD-004-API-DB. Удаляет подготовленное правило через DELETE. Проверяет отсутствие строки
     * независимым SQL-запросом и ошибку последующего GET.
     * Component-Integration (PostgreSQL в контейнере). После DELETE ищем строку напрямую. Так различаем физическое
     * удаление и случай, когда GET просто перестал показывать правило.
     */
    @Test @DisplayName("TAR-CRUD-004-API-DB: удаление убирает строку и делает правило недоступным")
    void deletesRule() throws Exception {
        UUID id=insertRule();
        mvc.perform(delete("/tariffs/rules/"+id)).andExpect(status().isNoContent()); assertThat(stored(id)).isEmpty();
        mvc.perform(get("/tariffs/rules/"+id)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    /**
     * TAR-CRUD-006-API-DB. Для отсутствующего UUID отправляет допустимую замену через PUT. Проверяет {@code
     * NOT_FOUND} и отсутствие новой строки после отказа.
     * Component-Integration (PostgreSQL в контейнере). Оставляем соседнее правило и меняем неизвестный UUID. Если
     * SELECT FOR UPDATE пропустит условие по UUID, найдём изменённого соседа.
     */
    @Test @DisplayName("TAR-CRUD-006-API-DB: замена отсутствующего правила отклоняется без создания строки")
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
     * TAR-CRUD-007-API-DB. Для отсутствующего UUID отправляет DELETE. Проверяет {@code NOT_FOUND}; строка с
     * этим UUID не появляется.
     * Component-Integration (PostgreSQL в контейнере). Оставляем соседнее правило. При DELETE по неизвестному UUID
     * ждём 404 и проверяем, что сосед цел. Заглушка не выполняет DELETE.
     */
    @Test @DisplayName("TAR-CRUD-007-API-DB: удаление отсутствующего правила отклоняется без создания строки")
    void rejectsMissingDelete() throws Exception {
        UUID neighbor = insertRule();
        var before = stored(neighbor);
        UUID id=UUID.randomUUID(); assertThat(stored(id)).isEmpty();
        mvc.perform(delete("/tariffs/rules/"+id)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        assertThat(stored(id)).isEmpty();
        assertThat(stored(neighbor)).isEqualTo(before);
    }

    /**
     * TAR-CRUD-009-API-DB. Пытается заменить существующее правило через PUT с равными границами. Проверяет
     * {@code VALIDATION_ERROR}; SQL и GET должны вернуть все прежние поля и версию.
     * Component-Integration (PostgreSQL в контейнере). Пытаемся заменить диапазон 0–500 ₽ на 100–100 ₽. После 400
     * сверяем все поля и версию 1. Так заметим запись до отказа.
     */
    @Test @DisplayName("TAR-CRUD-009-API-DB: отказ замены сохраняет все исходные колонки")
    void rejectsInvalidUpdate() throws Exception {
        UUID id=insertRule(); RuleRequest invalid=new RuleRequest(NON_FOOD,cityId,"RUB","100.00","100.00","0.20");
        mvc.perform(put("/tariffs/rules/"+id).contentType("application/json").content(mapper.writeValueAsString(invalid))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(stored(id)).containsExactly(new PersistedTariffRule(id,1,NON_FOOD,cityId,"RUB",new BigDecimal("0.00"),new BigDecimal("500.00"),new BigDecimal("0.200000")));
        assertThat(read(mvc.perform(get("/tariffs/rules/"+id)).andExpect(status().isOk()).andReturn(),Rule.class)).isEqualTo(new Rule(id,1,NON_FOOD,cityId,"RUB","0.00","500.00","0.20"));
    }

    /**
     * TAR-CRUD-010-API-DB. Через SQL меняет поля правила и устанавливает версию 2. GET должен вернуть именно
     * новые значения.
     * Component-Integration (PostgreSQL в контейнере). Меняем категорию и версию напрямую. Если GET продолжит
     * отдавать старое правило, увидим версию 1 вместо 2.
     */
    @Test @DisplayName("TAR-CRUD-010-API-DB: прямые изменения SQL становятся видимыми через GET")
    void readsDirectUpdate() throws Exception {
        UUID id=insertRule();
        jdbc.update("UPDATE tariff_rules SET version=2,product_type=?,lower_bound=5.00,upper_bound=NULL,markup_rate=0.30 WHERE tariff_rule_id=?",DRY_FOOD.name(),id);
        assertThat(read(mvc.perform(get("/tariffs/rules/"+id)).andExpect(status().isOk()).andReturn(),Rule.class)).isEqualTo(new Rule(id,2,DRY_FOOD,cityId,"RUB","5.00",null,"0.30"));
    }

    /**
     * TAR-CRUD-011-API-DB. Удаляет подготовленное правило напрямую через SQL. GET должен вернуть {@code
     * NOT_FOUND}.
     * Component-Integration (PostgreSQL в контейнере). Удаляем строку в обход API. Если GET отдаёт старое правило
     * вместо 404, он читает устаревшие данные.
     */
    @Test @DisplayName("TAR-CRUD-011-API-DB: прямое удаление SQL становится видимым через GET")
    void readsDirectDelete() throws Exception {
        UUID id=insertRule(); jdbc.update("DELETE FROM tariff_rules WHERE tariff_rule_id=?",id);
        mvc.perform(get("/tariffs/rules/"+id)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    /**
     * TAR-CRUD-012-API-DB. После подготовки правила через SQL запрашивает общий список. Отбирает правила
     * своего города и проверяет одну запись со всеми исходными условиями.
     * Component-Integration (PostgreSQL в контейнере). Добавляем одно правило для отдельного города. Только запрос
     * списка покажет, вернёт ли он ровно эту строку со всеми полями.
     */
    @Test @DisplayName("TAR-CRUD-012-API-DB: список содержит все поля подготовленного правила")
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
