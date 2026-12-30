package com.shop.warehouse.pyramid.logic;

import com.shop.warehouse.codec.DeliveryCodec;
import com.shop.warehouse.exception.DeliveryException;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.*;
import org.springframework.util.ReflectionUtils;
import java.lang.reflect.Method;
import java.util.Objects;
import static org.assertj.core.api.Assertions.*;

/**
 * Проверяем допустимые символы и длину номера поставки. Вызываем функцию напрямую, без HTTP, Spring, базы и
 * Kafka.
 */
@Tag("unit")
class WarehousePureLogicTest {
    private final DeliveryCodec codec = new DeliveryCodec(new ObjectMapper());

    /**
     * WH-LOGIC-001. Unit / Pure Functions. Передаём функции номер D-1. Проверяем, что она вернула его без
     * изменений. Для проверки формата не нужно создавать поставку с таким номером.
     */
    @Test @DisplayName("WH-LOGIC-001: Номер поставки D-1 принимается без изменений")
    void acceptsIdentifier() { assertThat(identifier("D-1")).isEqualTo("D-1"); }

    /**
     * WH-LOGIC-002. Unit / Pure Functions. В номере D 1 стоит пробел. Передаём строку в функцию и ждём
     * VALIDATION_ERROR. Если убрать пробел автоматически, можно открыть другую поставку.
     */
    @Test @DisplayName("WH-LOGIC-002: Пробел в номере поставки недопустим")
    void rejectsWhitespace() {
        assertThatThrownBy(() -> identifier("D 1")).isInstanceOfSatisfying(DeliveryException.class,
                error -> assertThat(error.code()).isEqualTo("VALIDATION_ERROR"));
    }

    /**
     * WH-LOGIC-003. Unit / Pure Functions. У номера поставки есть предел в 64 символа. Передаём функции строки
     * длиной 64 и 65 символов. Только вторая должна вызвать ошибку, ещё до записи в базу.
     */
    @Test @DisplayName("WH-LOGIC-003: В номере поставки допустимо 64 символа, 65 уже нет")
    void checksLengthBoundary() {
        assertThat(identifier("D".repeat(64))).hasSize(64);
        assertThatThrownBy(() -> identifier("D".repeat(65))).isInstanceOf(DeliveryException.class);
    }

    /**
     * Вызывает проверку идентификатора через {@code ReflectionUtils} без запуска приложения. Метод публичный и
     * может вызываться напрямую; здесь отражение используется для учебного сравнения способов вызова.
     *
     * @param value проверяемый идентификатор поставки
     * @return допустимый идентификатор без изменений
     */
    private String identifier(String value) {
        Method method = Objects.requireNonNull(ReflectionUtils.findMethod(DeliveryCodec.class, "identifier", String.class));
        return (String) ReflectionUtils.invokeMethod(method, codec, value);
    }
}
