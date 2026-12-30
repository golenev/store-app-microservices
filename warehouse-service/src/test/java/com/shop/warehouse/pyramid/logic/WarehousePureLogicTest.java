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
     * WH-LOGIC-001. Unit / Pure Functions. Передаём функции допустимый номер D-1. Ждём ту же строку без
     * изменений. Так заметим, если проверка номера отбросит дефис. При поиске в базе такой номер легко принять
     * за номер несуществующей поставки.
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
     * WH-LOGIC-003. Unit / Pure Functions. Передаём функции номера поставок длиной 64 и 65 символов. Первый
     * она должна принять, второй отклонить. Если проверять только результат записи в базу, можно не заметить,
     * что слишком длинный номер пропустила функция и отклонил уже сам PostgreSQL.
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
