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

/**
 * Проверяем ответы сервиса на запросы о наценке и изменении тарифов. Запросы обрабатывает контроллер, а
 * результаты поиска в базе задаёт тест.
 */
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
     * Н2. Component. Запрашиваем наценку в Петербурге для товара за 100 ₽. Тест задаёт ставку 14% только для
     * заданных города, цены, валюты и категории. Если сервис перепутает параметры, в ответе не будет ожидаемой
     * ставки, UUID и версии.
     *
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
     * Н2. Component. Для товара не нашли тарифа. Задаём пустой результат поиска и ждём 404 TARIFF_NOT_FOUND.
     * Так проверяем, что сервис не предложит продавать товар без наценки.
     */
    @Test
    void missingRuleIsNotAZeroRate() throws Exception {
        when(repository.matching(NON_FOOD, "SPB", "RUB", PRICE)).thenReturn(List.of());

        mvc.perform(get(QUOTE, NON_FOOD.name()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("TARIFF_NOT_FOUND"));
        verify(repository).matching(NON_FOOD, "SPB", "RUB", PRICE);
    }

    /**
     * Н2. Component. Для товара за 100 ₽ заглушка возвращает две ставки, 20% и 30%. Сервис должен сообщить о
     * конфликте 409, иначе магазин получит произвольно выбранную цену. Найдёт ли SQL обе ставки, проверяем
     * отдельно.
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
     * Н6. Component. Имитируем ситуацию, когда хранилище тарифов не отвечает на запрос. Задаём ошибку чтения и
     * проверяем, что сервис вернёт 503 DEPENDENCY_UNAVAILABLE. Для проверки этого ответа отключать базу не
     * нужно.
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
     * В4. Component. Одну неверную категорию передаём двумя способами, в запросе наценки и при создании
     * правила. Оба запроса должны получить 400 до обращения к базе. Готовый объект правила скрыл бы ошибку
     * разбора.
     *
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
     * В4. Component. При создании тарифа вместо названия категории передали число 0. Отправляем JSON в
     * контроллер и проверяем отказ до записи. Иначе сервис мог бы принять номер за первую категорию списка.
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
     * Т1. Component. В справочнике 999 правил, ещё одно добавить можно. Задаём это число в ответе репозитория и
     * проверяем порядок вызовов. Сервис запрашивает блокировку, считает правила и передаёт на запись тысячное
     * правило с тем же UUID, который вернул клиенту.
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
     * Т1. Component. В справочнике уже 1000 правил. По вызовам репозитория проверяем, что сервис запросил
     * блокировку до подсчёта и отказал без попытки вставить ещё одно правило. Для проверки границы достаточно
     * задать число 1000.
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
     * Т2. Component. Перед заменой тарифа сервис должен запросить блокировку именно того правила, которое
     * меняет. Сверяем UUID и порядок вызовов репозитория. Действие блокировки во второй транзакции этот тест не
     * проверяет.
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
     * Т4. Component. Запрашиваем тариф по UUID, которого нет в справочнике. Задаём пустой ответ репозитория и
     * проверяем, что клиент API получит 404 NOT_FOUND.
     */
    @Test
    void rejectsMissingRead() throws Exception {
        mvc.perform(get(RULE, ID)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        verify(repository).find(ID);
        verifyNoMoreInteractions(repository);
    }

    /**
     * Т4. Component. Пользователь пытается заменить правило, которого уже нет. Репозиторий не находит строку
     * для блокировки. Проверяем, что сервис ответил 404 и не пытался записать новые условия.
     */
    @Test
    void rejectsMissingUpdate() throws Exception {
        mvc.perform(put(RULE, ID).contentType("application/json").content(json.writeValueAsBytes(INPUT)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        verify(repository).lock(ID);
        verifyNoMoreInteractions(repository);
    }

    /**
     * Т4. Component. Пользователь удаляет уже удалённый тариф. Репозиторий сообщает, что не удалил ни одной
     * строки. Проверяем, что сервис вернул 404 и не сообщил об успешном удалении.
     */
    @Test
    void rejectsMissingDelete() throws Exception {
        mvc.perform(delete(RULE, ID)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        verify(repository).delete(ID);
        verifyNoMoreInteractions(repository);
    }

    /**
     * Т5. Component. При создании правила обе границы равны 100 ₽. В такой диапазон не попадает ни одна цена.
     * Проверяем, что сервис отклонил правило до первого обращения к репозиторию.
     */
    @Test
    void rejectsInvalidCreate() throws Exception {
        mvc.perform(post("/tariffs/rules").contentType("application/json").content(json.writeValueAsBytes(EMPTY_RANGE)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        verifyNoInteractions(repository);
    }

    /**
     * Т5. Component. При замене тарифа указали 100 ₽ и для нижней, и для верхней границы. По вызовам
     * репозитория видно, попытался ли сервис блокировать или менять запись до отказа. Откат в базе мог бы
     * скрыть эту попытку.
     */
    @Test
    void rejectsInvalidUpdate() throws Exception {
        mvc.perform(put(RULE, ID).contentType("application/json").content(json.writeValueAsBytes(EMPTY_RANGE)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        verifyNoInteractions(repository);
    }
}
