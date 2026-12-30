package com.shop.store.pyramid.logic;

import com.shop.store.codec.ShopInputValidator;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import com.shop.store.exception.ShopException;

import org.junit.jupiter.api.*;
import org.springframework.util.ReflectionUtils;
import java.lang.reflect.Method;
import java.util.Objects;
import static org.assertj.core.api.Assertions.*;

/**
 * Проверяем, какие цены принимает магазин. Передаём строки прямо в функцию проверки цены без запуска Spring,
 * базы и Kafka.
 */
@Tag("unit")
class StorePureLogicTest {
    private final ValidatorFactory factory = Validation.buildDefaultValidatorFactory();
    private final ShopInputValidator validator = new ShopInputValidator(factory.getValidator());

    /** Освобождает ресурсы Bean Validation после каждого независимого сценария. */
    @AfterEach
    void closeValidator() { factory.close(); }

    /**
     * STORE-LOGIC-001. Unit / Pure Functions. За товар просят 100,05 ₽. Напрямую вызываем функцию проверки цены
     * и сравниваем строку 100.05 с результатом. Так заметим потерю копеек до записи в базу.
     */
    @Test @DisplayName("STORE-LOGIC-001: Цена 100,05 ₽ сохраняется с точностью до копейки")
    void preservesExactPrice() { assertThat(price("100.05")).isEqualTo("100.05"); }

    /**
     * STORE-LOGIC-002. Unit / Pure Functions. Цена 0.00 записана в верном формате, но товар должен стоить
     * больше нуля. Передаём строку в функцию и ждём VALIDATION_ERROR. Для этого сам товар в каталоге не нужен.
     */
    @Test @DisplayName("STORE-LOGIC-002: Магазин отклоняет нулевую цену")
    void rejectsZeroPrice() {
        assertThatThrownBy(() -> price("0.00")).isInstanceOfSatisfying(ShopException.class,
                error -> assertThat(error.code()).isEqualTo("VALIDATION_ERROR"));
    }

    /**
     * STORE-LOGIC-003. Unit / Pure Functions. Вместо рублей и копеек передали 100.005. Функция должна отклонить
     * цену до округления. По сумме в денежном столбце мы бы уже не узнали, сколько цифр прислал поставщик.
     */
    @Test @DisplayName("STORE-LOGIC-003: Магазин отклоняет цену с тремя знаками после запятой")
    void rejectsExcessPrecision() {
        assertThatThrownBy(() -> price("100.005")).isInstanceOfSatisfying(ShopException.class,
                error -> assertThat(error.code()).isEqualTo("VALIDATION_ERROR"));
    }

    /**
     * Находит и вызывает непубличную проверку цены с указанной строкой. Объект создан напрямую и не обращается
     * к БД; отсутствие метода или ошибка проверки завершает вызов исключением.
     *
     * @param value проверяемая строковая цена
     * @return проверенная положительная цена без округления
     */
    private String price(String value) {
        Method method = Objects.requireNonNull(ReflectionUtils.findMethod(ShopInputValidator.class, "price", String.class));
        ReflectionUtils.makeAccessible(method);
        return (String) ReflectionUtils.invokeMethod(method, validator, value);
    }
}
