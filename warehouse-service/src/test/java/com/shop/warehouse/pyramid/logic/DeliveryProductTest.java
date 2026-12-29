package com.shop.warehouse.pyramid.logic;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shop.warehouse.codec.DeliveryCodec;
import com.shop.warehouse.exception.DeliveryException;
import com.shop.warehouse.messaging.DeliveryPublisher;
import com.shop.warehouse.model.ProductType;
import com.shop.warehouse.service.SupplierDeliveryService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.util.Locale;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("logic")
class DeliveryProductTest {
    private static final String PRODUCT = "b1000000-0000-4000-8000-000000000001";
    private static final String ITEM = """
            {"lineId":"L-1","productId":"%s","productType":"%s","shortName":"Товар",
             "description":"","quantity":10,"purchasePrice":"100.00","currency":"RUB"}
            """;
    private static final String EVENT = """
            {"eventId":"f1000000-0000-4000-8000-000000000001","eventType":"DeliveryReceived",
             "schemaVersion":1,"occurredAt":"2026-10-10T12:00:00Z","storeId":"S-1",
             "payload":{"deliveryId":"D-1","items":[%s]}}
            """;
    private final DeliveryCodec codec = new DeliveryCodec(new ObjectMapper());

    /**
     * Для каждой категории читает поставку с UUID в двух регистрах. Оба варианта должны давать
     * одну и ту же позицию и контрольную сумму для повторной доставки.
     * @param type проверяемая категория
     */
    @ParameterizedTest
    @EnumSource(ProductType.class)
    void acceptsEachCategory(ProductType type) {
        var original = codec.decode(EVENT.formatted(ITEM.formatted(PRODUCT, type)));
        var repeated = codec.decode(EVENT.formatted(ITEM.formatted(PRODUCT.toUpperCase(Locale.ROOT), type)));
        assertThat(original.rejection()).isNull();
        assertThat(original.items().getFirst().productType()).isEqualTo(type);
        assertThat(repeated.items().getFirst().productId()).isEqualTo(PRODUCT);
        assertThat(repeated.fingerprint()).isEqualTo(original.fingerprint());
    }

    /**
     * Отправляет поставку с неверным кодом через эмулятор и передаёт тот же JSON на вход обработчика.
     * Эмулятор должен отказать до публикации, а из сообщения нельзя принимать ни одной строки.
     * @param productId ошибочный код товара
     */
    @ParameterizedTest
    @ValueSource(strings = {"P-1", "", "1-1-1-1-1", "b1000000000040008000000000000001",
            "b1000000-0000-4000-8000-00000000000z", " b1000000-0000-4000-8000-000000000001"})
    void rejectsInvalidProductIdBeforePublishing(String productId) {
        String raw = EVENT.formatted(ITEM.formatted(productId, ProductType.DRY_FOOD));
        DeliveryPublisher publisher = mock(DeliveryPublisher.class);
        var supplier = new SupplierDeliveryService(codec, publisher, Clock.systemUTC());
        assertThatThrownBy(() -> supplier.publish(raw)).isInstanceOfSatisfying(DeliveryException.class,
                error -> assertThat(error.code()).isEqualTo("VALIDATION_ERROR"));
        verifyNoInteractions(publisher);
        var rejected = codec.decode(raw);
        assertThat(rejected.rejection().code()).isEqualTo("VALIDATION_ERROR");
        assertThat(rejected.items()).isEmpty();
    }

    /** Совпадение UUID у разных строк отклоняет всю поставку независимо от регистра букв. */
    @Test
    void rejectsDuplicateProductId() {
        String line = ITEM.formatted(PRODUCT, ProductType.FROZEN_FOOD);
        String other = line.replace("L-1", "L-2").replace(PRODUCT, PRODUCT.toUpperCase(Locale.ROOT));
        var rejected = codec.decode(EVENT.formatted(line + "," + other));
        assertThat(rejected.rejection().code()).isEqualTo("VALIDATION_ERROR");
        assertThat(rejected.items()).isEmpty();
    }

    /**
     * Передаёт старое имя, неизвестное значение или номер категории. Ни одно не является кодом товара из API.
     * @param invalidType недопустимое имя категории
     */
    @ParameterizedTest
    @ValueSource(strings = {"FOOD", "OTHER", "0", " NON_FOOD "})
    void rejectsUnknownCategory(String invalidType) {
        var result = codec.decode(EVENT.formatted(ITEM.formatted(PRODUCT, invalidType)));
        assertThat(result.rejection().code()).isEqualTo("VALIDATION_ERROR");
        assertThat(result.items()).isEmpty();
    }
}
