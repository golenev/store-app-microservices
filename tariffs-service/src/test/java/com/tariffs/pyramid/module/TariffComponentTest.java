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
     * Н2. Component. Запрашиваем наценку для товара за 100 ₽ в Петербурге. Заглушка вернёт 14% только для
     * заданных города, цены, валюты и категории. Сверяем ставку, UUID и версию в ответе. Проверка каждого поля
     * по отдельности не выявит, что сервис всегда ищет тариф Москвы.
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
     * Н2. Component. Для товара нет тарифа. Задаём пустой результат поиска и ждём от API ошибку 404
     * TARIFF_NOT_FOUND. Нулевая наценка сама по себе допустима. Проверяя только её формат, пропустим случай,
     * когда сервис подставляет ноль вместо сообщения об отсутствии тарифа.
     */
    @Test
    void missingRuleIsNotAZeroRate() throws Exception {
        when(repository.matching(NON_FOOD, "SPB", "RUB", PRICE)).thenReturn(List.of());

        mvc.perform(get(QUOTE, NON_FOOD.name()))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("TARIFF_NOT_FOUND"));
        verify(repository).matching(NON_FOOD, "SPB", "RUB", PRICE);
    }

    /**
     * Н2. Component. Для товара за 100 ₽ заглушка возвращает две ставки, 20% и 30%. Обе по отдельности
     * допустимы. Проверяем ответ сервиса, чтобы заметить, если он возьмёт первую ставку вместо отказа 409.
     * Найдёт ли SQL обе ставки, проверяем отдельно.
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
     * Н6. Component. Имитируем сбой чтения тарифов в репозитории. Ждём ответ API 503 DEPENDENCY_UNAVAILABLE.
     * Если проверить только исключение при поиске, пропустим ошибку контроллера, который вместо временного
     * сбоя сообщит складу, что тарифа нет.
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
     * В4. Component. При создании тарифа передаём в JSON число 0 вместо названия категории. Контроллер должен
     * отказать до обращения к репозиторию. Если сразу передать готовую категорию, не заметим, что при разборе
     * JSON число 0 превратилось в первую категорию списка.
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
     * Т1. Component. В справочнике 999 правил. Проверяем по вызовам репозитория, что сервис запросил
     * блокировку до подсчёта и передал на запись тысячное правило с тем же UUID, который вернул клиенту.
     * Простое сравнение 999 с лимитом пропустит подсчёт до блокировки.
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
     * Т1. Component. В справочнике 1000 правил. По вызовам репозитория проверяем, что сервис запросил
     * блокировку до подсчёта и отказал без попытки добавить ещё одно правило. Сравнение числа с лимитом не
     * покажет, что сервис успел вызвать вставку до отказа.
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
     * Т2. Component. Пользователь заменяет тариф. Сверяем UUID и порядок вызовов репозитория. Сначала сервис
     * должен запросить блокировку этого правила, затем изменить его. Даже при верных полях тарифа можно
     * заблокировать соседнее правило. Саму блокировку в PostgreSQL здесь не проверяем.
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
     * Т4. Component. Пользователь запрашивает тариф по UUID. Репозиторий не находит правило. Проверяем, что
     * API отвечает 404 NOT_FOUND. UUID записан верно, поэтому проверка его формата пропустит ответ 200 с
     * пустым телом вместо сообщения об ошибке.
     */
    @Test
    void rejectsMissingRead() throws Exception {
        mvc.perform(get(RULE, ID)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        verify(repository).find(ID);
        verifyNoMoreInteractions(repository);
    }

    /**
     * Т4. Component. Пользователь меняет тариф, который уже удалили. Репозиторий не нашёл строку для
     * блокировки. Ждём 404 и проверяем, что сервис не пытался записать новые условия. Проверка самих условий
     * не покажет, что сервис продолжил замену после неудачного поиска.
     */
    @Test
    void rejectsMissingUpdate() throws Exception {
        mvc.perform(put(RULE, ID).contentType("application/json").content(json.writeValueAsBytes(INPUT)))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        verify(repository).lock(ID);
        verifyNoMoreInteractions(repository);
    }

    /**
     * Т4. Component. Пользователь повторно удаляет тариф. Репозиторий сообщает, что не удалил ни одной строки.
     * Ждём от API отказ 404. Даже при правильном UUID сервис может проигнорировать результат удаления и снова
     * сообщить об успехе.
     */
    @Test
    void rejectsMissingDelete() throws Exception {
        mvc.perform(delete(RULE, ID)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        verify(repository).delete(ID);
        verifyNoMoreInteractions(repository);
    }

    /**
     * Т5. Component. При создании тарифа обе границы равны 100 ₽. В такой диапазон не попадает ни одна цена.
     * Проверяем отказ без обращений к репозиторию. Сравнение границ не покажет, что сервис уже запросил
     * блокировку всего справочника для заведомо неверного правила.
     */
    @Test
    void rejectsInvalidCreate() throws Exception {
        mvc.perform(post("/tariffs/rules").contentType("application/json").content(json.writeValueAsBytes(EMPTY_RANGE)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        verifyNoInteractions(repository);
    }

    /**
     * Т5. Component. При замене тарифа обе границы равны 100 ₽. Проверяем отказ и отсутствие вызовов
     * репозитория. Отдельная проверка диапазона не выявит попытку заблокировать или изменить правило до
     * отказа. После отката в базе следов такой попытки тоже не останется.
     */
    @Test
    void rejectsInvalidUpdate() throws Exception {
        mvc.perform(put(RULE, ID).contentType("application/json").content(json.writeValueAsBytes(EMPTY_RANGE)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        verifyNoInteractions(repository);
    }
}
