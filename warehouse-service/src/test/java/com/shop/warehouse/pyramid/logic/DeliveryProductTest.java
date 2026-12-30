package com.shop.warehouse.pyramid.logic;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shop.warehouse.codec.DeliveryCodec;
import com.shop.warehouse.exception.DeliveryException;
import com.shop.warehouse.messaging.DeliveryPublisher;
import com.shop.warehouse.model.ProductType;
import com.shop.warehouse.repository.DeliveryRepository;
import com.shop.warehouse.service.DeliveryService;
import com.shop.warehouse.service.SupplierDeliveryService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Clock;
import java.util.Locale;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@Tag("component")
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
     * П2. Component. Поставщик указал ноль единиц. Ждём от эмулятора ошибку 400 и проверяем, что он не вызвал
     * отправителя. Проверка одного количества не покажет, если эмулятор сначала отправит поставку в Kafka и
     * лишь потом сообщит об ошибке.
     */
    @Test
    void refusesZeroQuantityBeforeSending() {
        String item = ITEM.formatted(PRODUCT, ProductType.NON_FOOD).replace("\"quantity\":10", "\"quantity\":0");
        var publisher = mock(DeliveryPublisher.class);
        var supplier = new SupplierDeliveryService(codec, publisher, Clock.systemUTC());

        assertThatThrownBy(() -> supplier.publish(EVENT.formatted(item)))
                .isInstanceOfSatisfying(DeliveryException.class, error -> {
                    assertThat(error.status()).isEqualTo(400);
                    assertThat(error.code()).isEqualTo("VALIDATION_ERROR");
                });
        verifyNoInteractions(publisher);
    }

    /**
     * П3. Component. Склад получил сообщение неизвестной версии или с ключом другого магазина. Сверяем, что
     * обработчик передал в журнал исходный текст, топик, раздел и смещение без запроса данных магазина.
     * Проверка одного JSON пропустит неверный ключ, ведь он приходит отдельно от текста сообщения.
     *
     * @param version версия входного события
     * @param key ключ сообщения при магазине S-1 в теле
     */
    @ParameterizedTest
    @CsvSource({"2, S-1", "1, S-2"})
    void routesInvalidEnvelopeToDiagnostics(int version, String key) {
        String raw = EVENT.formatted(ITEM.formatted(PRODUCT, ProductType.NON_FOOD))
                .replace("\"schemaVersion\":1", "\"schemaVersion\":" + version);
        var repository = mock(DeliveryRepository.class);
        var receiver = new DeliveryService(repository, codec, Clock.systemUTC(), 30000);

        receiver.receive("inbound", 2, 15, key, raw);

        verify(repository).lockIngress();
        verify(repository).insertDiagnostic(eq("inbound"), eq(2), eq(15L), any(),
                eq("VALIDATION_ERROR"), anyString(), eq(raw));
        verifyNoMoreInteractions(repository);
    }

    /**
     * Component. Поставщик повторил код товара, изменив регистр букв. Для каждой категории сверяем код и
     * контрольную сумму после разбора обоих сообщений. Проверка одного UUID не покажет, что склад сравнивает
     * поставки по исходной записи кода и может ошибочно объявить конфликт.
     *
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
     * Component. Поставщик ошибся в коде товара. Проверяем, что эмулятор не вызвал отправителя. Передаём тот
     * же JSON прямо декодеру склада и ждём отказа по всей поставке. Даже если функция проверки UUID верна,
     * один из двух обработчиков мог её не вызвать.
     *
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

    /**
     * Component. Поставщик указал один товар в двух строках. В первой он записал UUID строчными буквами, во
     * второй заглавными. Проверяем, что эмулятор не отправит поставку, а при прямом обращении склад отклонит
     * обе строки. По одному UUID повтор не найти.
     */
    @Test
    void rejectsDuplicateProductId() {
        String line = ITEM.formatted(PRODUCT, ProductType.FROZEN_FOOD);
        String other = line.replace("L-1", "L-2").replace(PRODUCT, PRODUCT.toUpperCase(Locale.ROOT));
        String raw = EVENT.formatted(line + "," + other);
        DeliveryPublisher publisher = mock(DeliveryPublisher.class);
        var supplier = new SupplierDeliveryService(codec, publisher, Clock.systemUTC());
        assertThatThrownBy(() -> supplier.publish(raw)).isInstanceOfSatisfying(DeliveryException.class, error -> {
            assertThat(error.status()).isEqualTo(400);
            assertThat(error.code()).isEqualTo("VALIDATION_ERROR");
        });
        verifyNoInteractions(publisher);
        var rejected = codec.decode(raw);
        assertThat(rejected.rejection().code()).isEqualTo("VALIDATION_ERROR");
        assertThat(rejected.items()).isEmpty();
    }

    /**
     * Component. Вместо кода категории поставщик передал старое название, неизвестное значение или номер.
     * Читаем исходный JSON и проверяем, что склад отклонил поставку целиком. В готовой модели товара ошибка
     * ввода уже не видна.
     *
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
