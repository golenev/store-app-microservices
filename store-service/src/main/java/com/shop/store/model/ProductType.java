package com.shop.store.model;

import com.fasterxml.jackson.annotation.JsonCreator;

/** Категория товара, передаваемая по имени в контракте поставки. */
public enum ProductType {
    DRY_FOOD,
    FROZEN_FOOD,
    DRINKS_AND_ALCOHOL,
    NON_FOOD;

    /**
     * Читает точное имя категории из события без обрезки пробелов и подстановки по номеру.
     * @param code значение productType в JSON
     * @return категория товара
     * @throws IllegalArgumentException если такого имени нет
     */
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public static ProductType fromCode(String code) {
        return valueOf(code);
    }
}
