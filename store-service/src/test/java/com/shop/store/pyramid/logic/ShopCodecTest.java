package com.shop.store.pyramid.logic;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.shop.store.codec.ShopCodec;
import com.shop.store.codec.ShopInputValidator;
import com.shop.store.exception.ShopException;
import com.shop.store.model.ProductType;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

/**
 * Проверяем, как STORE читает запросы покупателей и сообщения склада, распознаёт повторные поставки и
 * отклоняет неверные данные. Для разбора JSON не нужны Spring, PostgreSQL и Kafka.
 */
@Tag("component")
class ShopCodecTest {
    private final ValidatorFactory factory = Validation.buildDefaultValidatorFactory();
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules()
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final ShopCodec codec = new ShopCodec(mapper, new ShopInputValidator(factory.getValidator()));
    private static final String PRODUCT_ID = "b1000000-0000-4000-8000-000000000001";
    private static final String OTHER_PRODUCT_ID = "b1000000-0000-4000-8000-000000000002";
    private static final String LINE = """
            {"lineId":"L-1","productId":"%s","productType":"%s","shortName":"Товар",
             "description":"","quantity":2,"purchasePrice":"100.05","currency":"RUB",
             "markupRate":"0.2","tariffRuleId":"12345678-1234-1234-1234-123456789abc",
             "tariffVersion":1,"salePrice":"120.06"}
            """.formatted(PRODUCT_ID, ProductType.NON_FOOD.name());
    private static final String GOODS = """
            {"eventId":"abcdefab-1234-1234-1234-123456789abc","eventType":"GoodsPosted","schemaVersion":1,
             "occurredAt":"2026-10-10T12:00:00Z","storeId":"S-1",
             "payload":{"deliveryId":"D-1","deliverySequence":1,"receivedAt":"2026-10-10T11:00:00Z",
             "postedAt":"2026-10-10T12:00:00Z","items":[%s]}}
            """.formatted(LINE);

    /** Освобождает ресурсы валидатора после каждого независимого сценария. */
    @AfterEach
    void closeValidator() { factory.close(); }

    /**
     * Component. В запросе на изменение корзины передаём максимальные количество и версию, при оформлении
     * версию 0. Сверяем значения после разбора JSON. Если декодер прочитает версию как 32-битное число,
     * потеряем цифры. С готовым объектом эту ошибку пропустим.
     */
    @Test
    void acceptsIntegerBoundaries() {
        var put = codec.put("{\"quantity\":2147483647,\"expectedCartVersion\":9007199254740991}");
        assertThat(put.quantity()).isEqualTo(Integer.MAX_VALUE);
        assertThat(put.expectedCartVersion()).isEqualTo(ShopCodec.MAX_VERSION);
        assertThat(codec.submit("{\"expectedCartVersion\":0}").expectedCartVersion()).isZero();
    }

    /**
     * Component. Проверяем запрос на изменение количества товара до передачи в сервис корзины. Если вместо
     * числа пришла строка, значение вне допустимых границ или есть лишнее поле, ждём ошибку 400. В готовом
     * объекте часть этих ошибок уже не видна.
     *
     * @param raw тело запроса, который магазин должен отклонить
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "{}", "null", "[]", "", "{",
            "{\"quantity\":1}", "{\"expectedCartVersion\":0}",
            "{\"quantity\":null,\"expectedCartVersion\":0}",
            "{\"quantity\":1,\"expectedCartVersion\":null}",
            "{\"quantity\":\"2\",\"expectedCartVersion\":0}",
            "{\"quantity\":2.0,\"expectedCartVersion\":0}",
            "{\"quantity\":true,\"expectedCartVersion\":0}",
            "{\"quantity\":[],\"expectedCartVersion\":0}",
            "{\"quantity\":0,\"expectedCartVersion\":0}",
            "{\"quantity\":2147483648,\"expectedCartVersion\":0}",
            "{\"quantity\":1,\"expectedCartVersion\":-1}",
            "{\"quantity\":1,\"expectedCartVersion\":9007199254740992}",
            "{\"quantity\":1,\"expectedCartVersion\":9223372036854775808}",
            "{\"quantity\":1,\"expectedCartVersion\":\"0\"}",
            "{\"quantity\":1,\"expectedCartVersion\":0.0}",
            "{\"quantity\":1,\"expectedCartVersion\":0,\"price\":1}",
            "{\"quantity\":1,\"quantity\":2,\"expectedCartVersion\":0}",
            "{\"quantity\":1,\"expectedCartVersion\":0} {}"
    })
    void rejectsInvalidPut(String raw) { assertInvalid(() -> codec.put(raw)); }

    /**
     * Component. При оформлении магазин ждёт версию корзины. Проверяем, что при неверной версии или лишних
     * полях декодер отклонит запрос. После преобразования в объект лишние поля могли бы потеряться.
     *
     * @param raw тело запроса, который магазин должен отклонить
     */
    @ParameterizedTest
    @ValueSource(strings = {"{}", "null", "[]", "{\"expectedCartVersion\":null}",
            "{\"expectedCartVersion\":\"0\"}", "{\"expectedCartVersion\":0.0}",
            "{\"expectedCartVersion\":false}", "{\"expectedCartVersion\":-1}",
            "{\"expectedCartVersion\":9007199254740992}",
            "{\"expectedCartVersion\":0,\"items\":[]}",
            "{\"expectedCartVersion\":0,\"expectedCartVersion\":1}",
            "{\"expectedCartVersion\":0} null"})
    void rejectsInvalidSubmit(String raw) { assertInvalid(() -> codec.submit(raw)); }

    /**
     * Component. Склад сообщил закупочную цену 100,05 ₽, ставку «0.2» и цену продажи 120,06 ₽. После разбора
     * сверяем UUID, время, ставку «0.200000» и цену. Отдельная проверка формата цены не покажет, если декодер
     * перепутал закупочную цену с продажной.
     */
    @Test
    void readsTypedGoods() {
        var result = codec.goods(GOODS);
        assertThat(result.event().eventId()).isEqualTo(UUID.fromString("abcdefab-1234-1234-1234-123456789abc"));
        assertThat(result.event().occurredAt()).isEqualTo(Instant.parse("2026-10-10T12:00:00Z"));
        assertThat(result.event().payload().items().getFirst().markupRate()).isEqualTo("0.200000");
        assertThat(result.event().payload().items().getFirst().salePrice()).isEqualTo("120.06");
    }

    /**
     * Component. Магазин должен узнать повтор поставки и после обновления. Передаём исходный JSON новому
     * декодеру и сравниваем контрольную сумму с результатом прежней версии. Если оба раза вызвать только новую
     * версию, можно не заметить, что она стала иначе читать те же данные.
     */
    @Test
    void preservesFingerprintFromPreviousCodec() {
        assertThat(codec.goods(GOODS).fingerprint())
                .isEqualTo("f554e4d1b1fa0dcc181dcb2cf145cd29e5e1a7bc7d85bbc0bac7c1cac2900944");
    }

    /**
     * Component. Склад повторил код товара с заглавными буквами в UUID. Для каждой категории сверяем код и
     * контрольную сумму после разбора двух сообщений. Функция может правильно менять регистр, а декодер
     * вычислит сумму раньше и примет повтор за изменение поставки.
     *
     * @param type тип товара для строки события
     */
    @ParameterizedTest
    @EnumSource(ProductType.class)
    void acceptsProductTypesAndNormalizesProductId(ProductType type) {
        String raw = GOODS.replace(ProductType.NON_FOOD.name(), type.name());
        var lower = codec.goods(raw);
        var upper = codec.goods(raw.replace(PRODUCT_ID, PRODUCT_ID.toUpperCase(Locale.ROOT)));

        var item = upper.event().payload().items().getFirst();
        assertThat(item.productType()).isEqualTo(type);
        assertThat(item.productId()).isEqualTo(PRODUCT_ID);
        assertThat(upper.fingerprint()).isEqualTo(lower.fingerprint());
    }

    /**
     * Component. В исходном JSON проверяем старый код товара, сокращённый UUID, неверный символ и пробелы по
     * краям. Ждём отказа декодера. Если заранее преобразовать код в UUID, не заметим, что декодер мог молча
     * исправить ошибку поставщика.
     *
     * @param productId недопустимый код продукта
     */
    @ParameterizedTest
    @ValueSource(strings = {"P-1", "1-1-1-1-1", "g1000000-0000-4000-8000-000000000001",
            " " + PRODUCT_ID, PRODUCT_ID + " "})
    void rejectsMalformedProductId(String productId) {
        assertInvalid(() -> codec.goods(GOODS.replace(PRODUCT_ID, productId)));
    }

    /**
     * Component. Вместо точного названия категории передаём устаревшее имя, номер или имя с пробелами. Декодер
     * должен отклонить сообщение. В готовой модели уже не видно, как поставщик записал категорию.
     *
     * @param value JSON-значение типа товара
     */
    @ParameterizedTest
    @ValueSource(strings = {"\"FOOD\"", "0", "\"0\"", "\" NON_FOOD \"", "\"non_food\""})
    void rejectsNonCanonicalProductType(String value) {
        assertInvalid(() -> codec.goods(GOODS.replace("\"" + ProductType.NON_FOOD.name() + "\"", value)));
    }

    /**
     * Component. Передаём количество строкой «2». ShopCodec должен её отклонить, а общий ObjectMapper
     * по-прежнему прочитать число 2. Проверяя только отказ ShopCodec, не заметим, что его настройки изменили
     * разбор других запросов в приложении.
     */
    @Test
    void doesNotModifyApplicationMapper() throws Exception {
        String raw = "{\"quantity\":\"2\",\"expectedCartVersion\":0}";
        assertInvalid(() -> codec.put(raw));
        assertThat(mapper.readValue(raw, com.shop.store.dto.PutItem.class).quantity()).isEqualTo(2);
    }

    /**
     * Component. Записываем пустую корзину без номера заявки в JSON и читаем её через ShopCodec. Должны
     * получить исходную корзину. Проверка отдельных полей не покажет, если при чтении сохранённой корзины
     * декодер по ошибке потребует номер заявки ещё до покупки.
     */
    @Test
    void preservesCartSnapshotReading() {
        var cart = new com.shop.store.dto.Cart("S-1", UUID.randomUUID(), 0, "OPEN",
                java.util.List.of(), "0.00", "RUB", null);
        assertThat(codec.cartSnapshot(codec.json(cart))).isEqualTo(cart);
    }

    /**
     * Component. Передаём декодеру поставку из 1000 разных товаров, затем добавляем ещё один. Первую поставку
     * он должен принять, вторую отклонить. По отдельности все строки верны. Если проверять только их, можно
     * пропустить поставку сверх лимита.
     */
    @Test
    void enforcesDeliverySizeLimit() {
        String thousand = java.util.stream.IntStream.range(0, 1000)
                .mapToObj(index -> LINE.replace("L-1", "L-" + index).replace(PRODUCT_ID, new UUID(0, index).toString()))
                .collect(java.util.stream.Collectors.joining(","));
        assertThat(codec.goods(GOODS.replace(LINE, thousand)).event().payload().items()).hasSize(1000);
        assertInvalid(() -> codec.goods(GOODS.replace(LINE, thousand + ","
                + LINE.replace("L-1", "L-1000").replace(PRODUCT_ID, new UUID(0, 1000).toString()))));
    }

    /**
     * Component. Склад повторил поставку, поменял порядок двух строк и дописал нули в конце ставки. После
     * разбора контрольные суммы должны совпасть. Проверка одной ставки не выявит, что из-за перестановки строк
     * магазин считает ту же поставку другой.
     */
    @Test
    void fingerprintIgnoresLineOrderAndMarkupScale() {
        String second = LINE.replace("L-1", "L-2").replace(PRODUCT_ID, OTHER_PRODUCT_ID);
        String firstOrder = GOODS.replace(LINE, LINE + "," + second);
        String reverseOrder = GOODS.replace(LINE, second + "," + LINE).replace("\"0.2\"", "\"0.200000\"");
        var first = codec.goods(firstOrder);
        var reversed = codec.goods(reverseOrder);
        assertThat(first.event()).isEqualTo(reversed.event());
        assertThat(first.fingerprint()).isEqualTo(reversed.fingerprint());
        assertThat(first.event().payload().items()).extracting(line -> line.lineId()).containsExactly("L-1", "L-2");
    }

    /**
     * Component. Под тем же номером поставки вместо двух единиц пришло три. После разбора контрольная сумма
     * должна измениться. Оба количества допустимы, поэтому проверка одного числа не покажет, что при сравнении
     * поставок количество забыли учесть.
     */
    @Test
    void fingerprintDetectsChangedDeliveryContent() {
        assertThat(codec.goods(GOODS).fingerprint())
                .isNotEqualTo(codec.goods(GOODS.replace("\"quantity\":2", "\"quantity\":3")).fingerprint());
    }

    /**
     * Component. В сообщении о приходе количество должно быть целым положительным числом. Передаём декодеру в
     * том числе строку «2» и число 2.0. Если он превратит их в целое 2, отдельная проверка положительного
     * количества пропустит ошибку формата.
     *
     * @param quantity JSON-значение количества
     */
    @ParameterizedTest
    @ValueSource(strings = {"\"2\"", "2.0", "null", "true", "0", "-1", "2147483648"})
    void rejectsInvalidGoodsQuantity(String quantity) {
        assertInvalid(() -> codec.goods(GOODS.replace("\"quantity\":2", "\"quantity\":" + quantity)));
    }

    /**
     * Component. В одной позиции пропускаем поле, передаём null или число вместо текста, добавляем лишнее поле.
     * Разбор всего сообщения должен завершиться ошибкой. В готовом объекте часть этих различий уже не видна.
     */
    @Test
    void rejectsMalformedNestedFields() {
        assertInvalid(() -> codec.goods(GOODS.replace("\"description\":\"\",", "")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"description\":\"\"", "\"description\":null")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"description\":\"\"", "\"description\":123")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"description\":\"\"", "\"description\":true")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"description\":\"\"", "\"description\":\"\",\"extra\":1")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"quantity\":2", "\"quantity\":2,\"quantity\":3")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"items\":[", "\"items\":[null,")));
    }

    /**
     * Component. Даже при верных данных товара магазин должен отклонить неизвестный тип или версию события.
     * Проверяем также пустую поставку и лишние поля на обоих уровнях JSON. Проверка отдельной строки этих
     * ошибок не покажет.
     */
    @Test
    void rejectsMalformedEnvelopeAndPayload() {
        assertInvalid(() -> codec.goods(GOODS.replace("GoodsPosted", "OrderSubmitted")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"schemaVersion\":1", "\"schemaVersion\":2")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"schemaVersion\":1,", "")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"schemaVersion\":1", "\"schemaVersion\":1.0")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"storeId\":\"S-1\"", "\"storeId\":1")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"storeId\":\"S-1\"", "\"storeId\":\"S-1\",\"extra\":1")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"deliverySequence\":1", "\"deliverySequence\":null")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"deliverySequence\":1", "\"deliverySequence\":9007199254740992")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"deliverySequence\":1", "\"deliverySequence\":1,\"extra\":1")));
        assertInvalid(() -> codec.goods(GOODS.replace(LINE, "")));
        assertInvalid(() -> codec.goods(GOODS + " {}"));
    }

    /**
     * Component. Один UUID можно записать разными способами. В исходном сообщении допускаем полную запись с
     * заглавными буквами и отклоняем сокращение, число и Base64. После преобразования в UUID исходный формат
     * уже не проверить.
     */
    @Test
    void preservesStrictUuidFormat() {
        assertInvalid(() -> codec.goods(GOODS.replace("abcdefab-1234-1234-1234-123456789abc", "1-1-1-1-1")));
        assertInvalid(() -> codec.goods(GOODS.replace("abcdefab-1234-1234-1234-123456789abc", "AAAAAAAAAAAAAAAAAAAAAA==")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"abcdefab-1234-1234-1234-123456789abc\"", "123")));
        assertInvalid(() -> codec.goods(GOODS.replace("12345678-1234-1234-1234-123456789abc", "1-1-1-1-1")));
        assertThat(codec.goods(GOODS.replace("abcdefab", "ABCDEFAB")).event().eventId())
                .isEqualTo(codec.goods(GOODS).event().eventId());
    }

    /**
     * Component. Проверяем, как склад указал время приёмки и проведения поставки. Декодер должен отклонить
     * неверные даты, смещение вместо UTC и нарушение порядка событий. После приведения к UTC исходное смещение
     * уже не видно.
     */
    @Test
    void preservesUtcAndTimestampRelations() {
        assertInvalid(() -> codec.goods(GOODS.replace("2026-10-10T12:00:00Z", "2026-10-10T12:00:00+00:00")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"2026-10-10T12:00:00Z\"", "123")));
        assertInvalid(() -> codec.goods(GOODS.replace("2026-10-10T12:00:00Z", "invalidZ")));
        assertInvalid(() -> codec.goods(GOODS.replace("2026-10-10T11:00:00Z", "2026-10-10T13:00:00Z")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"postedAt\":\"2026-10-10T12:00:00Z\"",
                "\"postedAt\":\"2026-10-10T12:01:00Z\"")));
    }

    /**
     * Component. У двух строк совпал номер строки или код товара. Проверяем отказ по всей поставке. По
     * отдельности каждая строка могла бы пройти проверку, и магазин дважды учёл бы товар.
     */
    @Test
    void rejectsDuplicateLinesAndProducts() {
        assertInvalid(() -> codec.goods(GOODS.replace(LINE, LINE + "," + LINE.replace(PRODUCT_ID, OTHER_PRODUCT_ID))));
        assertInvalid(() -> codec.goods(GOODS.replace(LINE, LINE + "," + LINE.replace("L-1", "L-2"))));
        String sameProduct = LINE.replace("L-1", "L-2").replace(PRODUCT_ID, PRODUCT_ID.toUpperCase(Locale.ROOT));
        assertInvalid(() -> codec.goods(GOODS.replace(LINE, LINE + "," + sameProduct)));
    }

    /**
     * Component. В сообщении о приходе за 100,05 ₽ со ставкой 20% меняем цену продажи со 120,06 на 120,07 ₽.
     * По отдельности все три поля верны. Только при разборе всей строки видно, что магазин принял бы лишнюю
     * копейку. Отдельно проверяем формат, точность и запрет нулевой цены.
     */
    @Test
    void rejectsInvalidMoneyAndMarkup() {
        assertInvalid(() -> codec.goods(GOODS.replace("100.05", "0.00")));
        assertInvalid(() -> codec.goods(GOODS.replace("100.05", "100.005")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"100.05\"", "100.05")));
        assertInvalid(() -> codec.goods(GOODS.replace("120.06", "120.07")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"0.2\"", "\"0.2000001\"")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"0.2\"", "0.2")));
    }

    /**
     * Component. В названии допустимо 255 символов, в описании 2000. Заполняем поля эмодзи до предела, затем
     * добавляем по одному. Так заметим, если декодер считает эмодзи за два символа. Проверка длины одной
     * строки не выявит, что к описанию применили лимит названия.
     */
    @Test
    void countsUnicodeCodePoints() {
        assertThat(codec.goods(GOODS.replace("Товар", "😀".repeat(255))).event().payload().items()).hasSize(1);
        assertInvalid(() -> codec.goods(GOODS.replace("Товар", "😀".repeat(256))));
        assertInvalid(() -> codec.goods(GOODS.replace("Товар", "   ")));
        assertThat(codec.goods(GOODS.replace("\"description\":\"\"",
                "\"description\":\"" + "😀".repeat(2000) + "\"")).event().payload().items()).hasSize(1);
        assertInvalid(() -> codec.goods(GOODS.replace("\"description\":\"\"",
                "\"description\":\"" + "😀".repeat(2001) + "\"")));
    }

    /**
     * Component. В строке прихода меняем код товара, категорию, валюту или версию тарифа на недопустимое
     * значение. Проверяем отказ по всему сообщению. Отдельная проверка версии может правильно отклонять ноль,
     * даже если декодер вообще не проверяет поле tariffVersion внутри строки.
     */
    @Test
    void validatesPostedLineConstraints() {
        assertInvalid(() -> codec.goods(GOODS.replace("L-1", "-invalid")));
        assertInvalid(() -> codec.goods(GOODS.replace(PRODUCT_ID, "x".repeat(65))));
        assertInvalid(() -> codec.goods(GOODS.replace("\"" + PRODUCT_ID + "\"", "123")));
        assertInvalid(() -> codec.goods(GOODS.replace(ProductType.NON_FOOD.name(), "UNKNOWN")));
        assertInvalid(() -> codec.goods(GOODS.replace("RUB", "USD")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"tariffVersion\":1", "\"tariffVersion\":0")));
        assertInvalid(() -> codec.goods(GOODS.replace("\"tariffVersion\":1", "\"tariffVersion\":9007199254740992")));
    }

    /**
     * Читает неверный запрос; проверяет одновременно HTTP 400 и стабильный код ошибки контракта.
     * @param action вызов чтения самостоятельного некорректного запроса
     */
    private void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ShopException.class, error -> {
            assertThat(error.status()).isEqualTo(400);
            assertThat(error.code()).isEqualTo("VALIDATION_ERROR");
        });
    }
}
