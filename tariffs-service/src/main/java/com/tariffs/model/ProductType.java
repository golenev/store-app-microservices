package com.tariffs.model;

import com.fasterxml.jackson.annotation.JsonCreator;

/** Коды категорий товаров для выбора тарифного правила в обоих городах. */
public enum ProductType {
    DRY_FOOD,
    FROZEN_FOOD,
    DRINKS_AND_ALCOHOL,
    NON_FOOD;

    /**
     * Принимает из JSON только точное имя категории. Порядковый номер и неизвестное имя
     * отклоняются при чтении запроса, до записи правила.
     *
     * @param code код категории в запросе
     * @return категория с указанным кодом
     */
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static ProductType fromCode(String code) {
        return valueOf(code);
    }
}
