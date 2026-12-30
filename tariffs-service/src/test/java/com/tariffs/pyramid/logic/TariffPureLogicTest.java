package com.tariffs.pyramid.logic;

import com.tariffs.repository.TariffRuleRepository;
import org.junit.jupiter.api.*;
import org.springframework.util.ReflectionUtils;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.Objects;
import static org.assertj.core.api.Assertions.*;

/**
 * Проверяем, в каком виде сервис возвращает ставку. Передаём десятичное число функции форматирования в
 * репозитории. Подключение к базе не требуется.
 */
@Tag("unit")
class TariffPureLogicTest {
    private final TariffRuleRepository repository = new TariffRuleRepository(null);

    /**
     * TAR-LOGIC-001. Unit / Pure Functions. Из базы ставка приходит как 0.200000. Вызываем функцию
     * форматирования и ждём строку 0.20. При сравнении чисел разницы между 0.2 и 0.20 не видно.
     */
    @Test @DisplayName("TAR-LOGIC-001: Ставка 0.200000 записывается как 0.20")
    void removesTrailingZeros() { assertThat(format("0.200000")).isEqualTo("0.20"); }

    /**
     * TAR-LOGIC-002. Unit / Pure Functions. У ставки 0.123456 значимы все шесть цифр. Сверяем строку до расчёта
     * цены. Округление цены до копеек могло бы скрыть потерю последних цифр ставки.
     */
    @Test @DisplayName("TAR-LOGIC-002: В ставке 0.123456 сохраняются все шесть цифр после точки")
    void preservesFractionalPrecision() { assertThat(format("0.123456")).isEqualTo("0.123456"); }

    /**
     * TAR-LOGIC-003. Unit / Pure Functions. Для нулевой наценки функция должна преобразовать 0.000000 в строку
     * 0.00. Числовое сравнение пропустило бы ответ 0 без обязательных знаков после точки.
     */
    @Test @DisplayName("TAR-LOGIC-003: Нулевая ставка записывается как 0.00")
    void formatsZero() { assertThat(format("0.000000")).isEqualTo("0.00"); }

    /**
     * Находит и вызывает непубличный метод {@code formatRate} через {@code ReflectionUtils}. Подключение к БД
     * не передаётся: выбранный метод использует только аргумент и не выполняет SQL.
     *
     * @param value строковая наценка для проверки форматирования
     * @return наценка строкой без лишних нулей, минимум с двумя знаками после точки
     */
    private String format(String value) {
        Method method = Objects.requireNonNull(ReflectionUtils.findMethod(TariffRuleRepository.class, "formatRate", BigDecimal.class));
        ReflectionUtils.makeAccessible(method);
        return (String) ReflectionUtils.invokeMethod(method, repository, new BigDecimal(value));
    }
}
