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

/** Проверяет строгий входной контракт STORE и нормализацию без Spring, БД и Kafka. */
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
     * Передаёт крайние допустимые числа; ожидает точные значения без потери разрядов.
     * Component. Здесь мы читаем числа из JSON, потому что готовый объект не покажет потерю разрядов на входе.
     */
    @Test
    void acceptsIntegerBoundaries() {
        var put = codec.put("{\"quantity\":2147483647,\"expectedCartVersion\":9007199254740991}");
        assertThat(put.quantity()).isEqualTo(Integer.MAX_VALUE);
        assertThat(put.expectedCartVersion()).isEqualTo(ShopCodec.MAX_VERSION);
        assertThat(codec.submit("{\"expectedCartVersion\":0}").expectedCartVersion()).isZero();
    }

    /**
     * Передаёт неверные типы, границы и структуру изменения корзины; каждый ввод получает HTTP 400.
     * Component. Здесь мы передаём сырой JSON, чтобы обнаружить пропуск неверных типов и лишних полей до изменения
     * корзины.
     * @param raw самостоятельный некорректный JSON-запрос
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
     * Передаёт неверную версию или лишние поля оформления; запрос отклоняется до бизнес-операции.
     * Component. Здесь мы вызываем декодер оформления. У готового объекта уже не видно, пытался ли клиент
     * подставить лишнее поле.
     * @param raw самостоятельный некорректный JSON-запрос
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
     * Читает допустимую поставку; сохраняет даты, UUID и точную цену, нормализует наценку.
     * Component. Здесь мы читаем реальное сообщение, чтобы заметить порчу даты, кода или цены до сохранения.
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
     * Для фиксированной поставки сравнивает сумму с результатом ShopCodec из базовой master.
     * Component. Здесь мы пропускаем сообщение через декодер и сверяем с известным значением. Иначе старая поставка
     * может перестать распознаваться как повтор.
     */
    @Test
    void preservesFingerprintFromPreviousCodec() {
        assertThat(codec.goods(GOODS).fingerprint())
                .isEqualTo("f554e4d1b1fa0dcc181dcb2cf145cd29e5e1a7bc7d85bbc0bac7c1cac2900944");
    }

    /**
     * Читает GoodsPosted каждой допустимой категории. Варианты регистра UUID должны давать
     * одну и ту же строку товара, категорию и контрольную сумму поставки.
     * Component. Здесь мы сравниваем разбор двух сообщений, потому что сохранение в БД могло бы скрыть разницу в
     * регистре.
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
     * Передаёт старый код товара, сокращённый UUID, неверный символ и пробелы по краям.
     * Ни одно значение нельзя исправлять перед проверкой формата.
     * Component. Здесь мы проверяем исходный JSON. В готовом UUID не видно, что декодер исправил недопустимую
     * запись.
     * @param productId недопустимый код продукта
     */
    @ParameterizedTest
    @ValueSource(strings = {"P-1", "1-1-1-1-1", "g1000000-0000-4000-8000-000000000001",
            " " + PRODUCT_ID, PRODUCT_ID + " "})
    void rejectsMalformedProductId(String productId) {
        assertInvalid(() -> codec.goods(GOODS.replace(PRODUCT_ID, productId)));
    }

    /**
     * Подставляет старую категорию, порядковый номер и изменённое имя. Обработчик обязан
     * отклонить их без приведения к другой категории и без удаления пробелов.
     * Component. Здесь мы вызываем настоящий декодер. Из готовой константы нельзя узнать, принял ли он порядковый
     * номер вместо имени.
     * @param value JSON-значение типа товара
     */
    @ParameterizedTest
    @ValueSource(strings = {"\"FOOD\"", "0", "\"0\"", "\" NON_FOOD \"", "\"non_food\""})
    void rejectsNonCanonicalProductType(String value) {
        assertInvalid(() -> codec.goods(GOODS.replace("\"" + ProductType.NON_FOOD.name() + "\"", value)));
    }

    /**
     * Строгий reader отклоняет строковое число; общий mapper приложения сохраняет прежние настройки.
     * Component. Здесь мы передаём строку «2» и в ShopCodec, и в общий ObjectMapper. Первый должен отказать,
     * второй вернуть число 2. Два отказа покажут, что ShopCodec изменил общие настройки.
     */
    @Test
    void doesNotModifyApplicationMapper() throws Exception {
        String raw = "{\"quantity\":\"2\",\"expectedCartVersion\":0}";
        assertInvalid(() -> codec.put(raw));
        assertThat(mapper.readValue(raw, com.shop.store.dto.PutItem.class).quantity()).isEqualTo(2);
    }

    /**
     * Сохранённая пустая корзина с отсутствующим submissionId читается прежним mapper без входных ограничений.
     * Component. Здесь мы читаем готовый снимок, потому что новые ограничения входных запросов могут помешать
     * открыть старую корзину.
     */
    @Test
    void preservesCartSnapshotReading() {
        var cart = new com.shop.store.dto.Cart("S-1", UUID.randomUUID(), 0, "OPEN",
                java.util.List.of(), "0.00", "RUB", null);
        assertThat(codec.cartSnapshot(codec.json(cart))).isEqualTo(cart);
    }

    /**
     * Принимает 1000 разных строк и отклоняет 1001; размер проверяется до обработки цены и повторов.
     * Component. Здесь мы передаём массив прямо декодеру. Так отличаем его предел в 1000 строк от ограничения
     * размера сообщения в Kafka.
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
     * Переставляет две разные строки и меняет запись наценки; нормализованные события и суммы совпадают.
     * Component. Здесь мы разбираем оба сообщения целиком. Иначе перестановка строк может превратить повтор в
     * ошибочный конфликт.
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
     * Меняет содержимое поставки при прежнем deliveryId; контрольная сумма должна измениться.
     * Component. Здесь мы меняем содержимое до разбора. Так видно, если разные поставки получат одну контрольную
     * сумму ещё до сравнения с БД.
     */
    @Test
    void fingerprintDetectsChangedDeliveryContent() {
        assertThat(codec.goods(GOODS).fingerprint())
                .isNotEqualTo(codec.goods(GOODS.replace("\"quantity\":2", "\"quantity\":3")).fingerprint());
    }

    /**
     * Подставляет неверное скалярное значение в строку поставки; сохраняется строгость JSON-типов.
     * Component. Здесь мы передаём исходный JSON, чтобы заметить неявное преобразование другого типа в допустимое
     * число.
     * @param quantity JSON-значение количества
     */
    @ParameterizedTest
    @ValueSource(strings = {"\"2\"", "2.0", "null", "true", "0", "-1", "2147483648"})
    void rejectsInvalidGoodsQuantity(String quantity) {
        assertInvalid(() -> codec.goods(GOODS.replace("\"quantity\":2", "\"quantity\":" + quantity)));
    }

    /**
     * Передаёт пропущенное, null, числовое и лишнее строковое поле во вложенной позиции; все отклоняются.
     * Component. Здесь мы передаём целое сообщение, потому что в готовой позиции отсутствие поля и явный null могут
     * выглядеть одинаково.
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
     * Передаёт неизвестный тип/версию, пустые позиции и лишние поля конверта/содержимого; они отклоняются.
     * Component. Здесь мы проверяем декодер целиком. Проверка только вложенной строки пропустила бы ошибку оболочки
     * сообщения.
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
     * Сокращённый, числовой и base64 UUID отклоняются; полный UUID в верхнем регистре принимается.
     * Component. Здесь мы передаём разные представления UUID. В типизированном поле виден лишь результат
     * преобразования.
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
     * Даты с другим смещением, числовые и повреждённые даты отклоняются; нарушенный порядок тоже.
     * Component. Здесь мы разбираем обе даты события вместе. Готовый момент времени уже не показывает исходный
     * часовой пояс.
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
     * Две строки с одинаковым lineId или productId отклоняются независимо от других полей.
     * Component. Здесь мы передаём сразу две строки, потому что по одной строке повтор товара или номера позиции не
     * определить.
     */
    @Test
    void rejectsDuplicateLinesAndProducts() {
        assertInvalid(() -> codec.goods(GOODS.replace(LINE, LINE + "," + LINE.replace(PRODUCT_ID, OTHER_PRODUCT_ID))));
        assertInvalid(() -> codec.goods(GOODS.replace(LINE, LINE + "," + LINE.replace("L-1", "L-2"))));
        String sameProduct = LINE.replace("L-1", "L-2").replace(PRODUCT_ID, PRODUCT_ID.toUpperCase(Locale.ROOT));
        assertInvalid(() -> codec.goods(GOODS.replace(LINE, LINE + "," + sameProduct)));
    }

    /**
     * Нулевая, дробная и числовая цена, неверная наценка и неправильный результат расчёта отклоняются.
     * Component. Здесь мы проверяем поля в одном сообщении. По отдельности корректные цена и наценка могут дать
     * неверный итог.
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
     * Проверяет ограничения имён в кодовых точках: 255 emoji допустимы, 256 превышают предел.
     * Component. Здесь мы пропускаем символы через настоящий декодер и проверку длины, чтобы заметить ошибочный
     * подсчёт частей одного символа.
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
     * Передаёт неверные идентификаторы, тип товара, валюту и версию тарифа; ограничения DTO отклоняют событие.
     * Component. Здесь мы разбираем сообщение целиком, потому что при чтении может не запуститься проверка
     * вложенных полей.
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
