package com.tariffs.pyramid.module;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tariffs.controller.TariffRuleController;
import com.tariffs.dto.RuleRequest;
import com.tariffs.exception.TariffErrorHandler;
import com.tariffs.model.ProductType;
import com.tariffs.model.Rule;
import com.tariffs.repository.TariffRuleRepository;
import com.tariffs.service.TariffQuoteService;
import com.tariffs.service.TariffRuleService;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.tariffs.model.ProductType.NON_FOOD;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Запускает обработчики, валидацию и выбор тарифа. Ответы репозитория задаёт тест, SQL и сеть не нужны. */
@Tag("component")
class TariffComponentTest {
    private static final UUID ID = UUID.fromString("10000000-0000-4000-8000-000000000001");
    private static final RuleRequest INPUT = new RuleRequest(NON_FOOD, "SPB", "RUB", "0.00", "500.00", "0.21");
    private static final RuleRequest EMPTY_RANGE = new RuleRequest(NON_FOOD, "SPB", "RUB", "100.00", "100.00", "0.21");
    private static final String QUOTE = "/tariffs/quote?productType={type}&cityId=SPB&purchasePrice=100.00&currency=RUB";
    private static final String RULE = "/tariffs/rules/{id}";
    private static final BigDecimal PRICE = new BigDecimal("100.00");
    private final TariffRuleRepository repository = mock(TariffRuleRepository.class);
    private final ObjectMapper json = new ObjectMapper();
    private final ValidatorFactory validation = Validation.buildDefaultValidatorFactory();
    private MockMvc mvc;

    /** Создаёт для каждого запроса теста общий обработчик ошибок и настоящие сервисы с подменённым репозиторием. */
    @BeforeEach
    void prepare() {
        var rules = new TariffRuleService(repository, validation.getValidator());
        var controller = new TariffRuleController(rules, new TariffQuoteService(rules));
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new TariffErrorHandler(Clock.systemUTC())).build();
    }

    /** Освобождает ресурсы проверки входных данных после сценария. */
    @AfterEach
    void closeValidator() {
        validation.close();
    }

    /**
     * Н2. Component. Здесь мы подменяем только поиск правила. Если обработчик перепутает город, тип или цену, он не
     * получит ожидаемую ставку, UUID и версию.
     * @param type допустимый тип товара в запросе наценки
     */
    @ParameterizedTest
    @EnumSource(ProductType.class)
    void quotesRequestedProductType(ProductType type) throws Exception {
        var rule = new Rule(ID, 2, type, "SPB", "RUB", "0.00", "500.00", "0.14");
        when(repository.matching(type, "SPB", "RUB", PRICE)).thenReturn(List.of(rule));

        mvc.perform(get(QUOTE, type.name()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.markupRate").value("0.14"))
                .andExpect(jsonPath("$.tariffRuleId").value(ID.toString()))
                .andExpect(jsonPath("$.tariffVersion").value(2));
    }

    /**
     * Н2. Component. Здесь мы задаём пустой результат поиска, чтобы отличить 404 от ошибочной нулевой наценки без
     * подготовки БД.
     */
    @Test
    void missingRuleIsNotAZeroRate() throws Exception {
        when(repository.matching(NON_FOOD, "SPB", "RUB", PRICE)).thenReturn(List.of());

        mvc.perform(get(QUOTE, NON_FOOD.name()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("TARIFF_NOT_FOUND"));
        verify(repository).matching(NON_FOOD, "SPB", "RUB", PRICE);
    }

    /**
     * Н2. Component. Здесь мы просим ставку для 100 ₽ и возвращаем из заглушки 20% и 30%. Если сервис выберет
     * первую ставку вместо ответа 409, тест упадёт. Сам поиск по цене здесь не выполняется.
     */
    @Test
    void rejectsAmbiguousQuote() throws Exception {
        var first = new Rule(ID, 1, NON_FOOD, "SPB", "RUB", "0.00", "500.00", "0.20");
        var second = new Rule(UUID.randomUUID(), 1, NON_FOOD, "SPB", "RUB", "50.00", "150.00", "0.30");
        when(repository.matching(NON_FOOD, "SPB", "RUB", PRICE)).thenReturn(List.of(first, second));

        mvc.perform(get(QUOTE, NON_FOOD.name()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TARIFF_AMBIGUOUS"));
    }

    /**
     * Н6. Component. Здесь мы имитируем ошибку чтения, чтобы проверить ответ 503 без отключения БД. Настоящий обрыв
     * соединения этот тест не проверяет.
     */
    @Test
    void reportsUnavailableStorage() throws Exception {
        when(repository.matching(NON_FOOD, "SPB", "RUB", PRICE))
                .thenThrow(new DataAccessResourceFailureException("Ошибка чтения"));

        mvc.perform(get(QUOTE, NON_FOOD.name()))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
    }

    /**
     * В4. Component. Здесь мы передаём неверную категорию через URL и JSON. У готового объекта уже не видно, какой
     * способ ввода пропустил ошибку до обращения к БД.
     * @param invalid неизвестная категория или недопустимое написание
     */
    @ParameterizedTest
    @ValueSource(strings = {"FOOD", "UNDEFINED", "0", " DRY_FOOD ", "dry_food"})
    void rejectsUnsupportedProductType(String invalid) throws Exception {
        ObjectNode body = json.valueToTree(INPUT);
        body.put("productType", invalid);
        mvc.perform(get(QUOTE, invalid))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(post("/tariffs/rules").contentType("application/json").content(body.toString()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        verifyNoInteractions(repository);
    }

    /**
     * В4. Component. Здесь мы отправляем число вместо имени в JSON. Вызов сервиса с готовым перечислением скрыл бы
     * принятие порядкового номера.
     */
    @Test
    void rejectsNumericCategory() throws Exception {
        ObjectNode body = json.valueToTree(INPUT);
        body.put("productType", 0);
        mvc.perform(post("/tariffs/rules").contentType("application/json").content(body.toString()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        verifyNoInteractions(repository);
    }

    /**
     * Т1. Component. Здесь мы задаём 999 правил и наблюдаем команды репозиторию. Ошибка на единицу запретит
     * последнюю вставку, а пропуск блокировки виден до подсчёта.
     */
    @Test
    void createsLastRuleWithinLimit() throws Exception {
        when(repository.count()).thenReturn(999L);
        when(repository.find(any(UUID.class))).thenAnswer(call -> Optional.of(
                new Rule(call.getArgument(0), 1, NON_FOOD, "SPB", "RUB", "0.00", "500.00", "0.21")));

        var response = mvc.perform(post("/tariffs/rules").contentType("application/json").content(json.writeValueAsBytes(INPUT)))
                .andExpect(status().isCreated()).andReturn().getResponse();
        UUID created = json.readValue(response.getContentAsByteArray(), Rule.class).tariffRuleId();
        var order = inOrder(repository);
        order.verify(repository).lockCatalog();
        order.verify(repository).count();
        order.verify(repository).insert(created, INPUT);
        order.verify(repository).find(created);
    }

    /**
     * Т1. Component. Здесь мы задаём ровно 1000 правил. Без подготовки тысячи строк видим, что сервис проверяет
     * лимит под блокировкой и не пытается вставить лишнее правило.
     */
    @Test
    void refusesCreationAtCatalogLimit() throws Exception {
        when(repository.count()).thenReturn(1000L);

        mvc.perform(post("/tariffs/rules").contentType("application/json").content(json.writeValueAsBytes(INPUT)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        var order = inOrder(repository);
        order.verify(repository).lockCatalog();
        order.verify(repository).count();
        verify(repository, never()).insert(any(), any());
    }

    /**
     * Т2. Component. Здесь мы наблюдаем вызовы репозитория. При замене можно запросить блокировку по чужому UUID
     * или начать запись до блокировки.
     */
    @Test
    void locksTargetBeforeReplacement() throws Exception {
        var oldRule = new Rule(ID, 1, NON_FOOD, "SPB", "RUB", "0.00", "500.00", "0.21");
        var change = new RuleRequest(NON_FOOD, "SPB", "RUB", "5.00", null, "0.30");
        when(repository.lock(ID)).thenReturn(Optional.of(oldRule));
        when(repository.find(ID)).thenReturn(Optional.of(new Rule(ID, 2, NON_FOOD, "SPB", "RUB", "5.00", null, "0.30")));

        mvc.perform(put(RULE, ID).contentType("application/json").content(json.writeValueAsBytes(change)))
                .andExpect(status().isOk());
        var order = inOrder(repository);
        order.verify(repository).lock(ID);
        order.verify(repository).replace(ID, change);
    }

    /**
     * Т4. Component. Здесь мы задаём отсутствие правила и проверяем ответ 404. Ошибку выбора статуса видно без SQL.
     */
    @Test
    void rejectsMissingRead() throws Exception {
        mvc.perform(get(RULE, ID)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        verify(repository).find(ID);
        verifyNoMoreInteractions(repository);
    }

    /**
     * Т4. Component. Здесь мы задаём отсутствие строки при блокировке. Сразу увидим, если обработчик после 404
     * попытается изменить правило.
     */
    @Test
    void rejectsMissingUpdate() throws Exception {
        mvc.perform(put(RULE, ID).contentType("application/json").content(json.writeValueAsBytes(INPUT)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        verify(repository).lock(ID);
        verifyNoMoreInteractions(repository);
    }

    /**
     * Т4. Component. Здесь мы задаём удаление нуля строк. Ошибочный ответ 204 вместо 404 обнаружим без реальной БД.
     */
    @Test
    void rejectsMissingDelete() throws Exception {
        mvc.perform(delete(RULE, ID)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        verify(repository).delete(ID);
        verifyNoMoreInteractions(repository);
    }

    /**
     * Т5. Component. Здесь мы подаём равные границы при создании. Вызовы репозитория покажут даже попытку записи,
     * скрытую последующим откатом.
     */
    @Test
    void rejectsInvalidCreate() throws Exception {
        mvc.perform(post("/tariffs/rules").contentType("application/json").content(json.writeValueAsBytes(EMPTY_RANGE)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        verifyNoInteractions(repository);
    }

    /**
     * Т5. Component. Здесь мы заменяем диапазон пустым. По вызовам репозитория видно, дошёл ли неверный запрос до
     * блокировки или записи.
     */
    @Test
    void rejectsInvalidUpdate() throws Exception {
        mvc.perform(put(RULE, ID).contentType("application/json").content(json.writeValueAsBytes(EMPTY_RANGE)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        verifyNoInteractions(repository);
    }
}
