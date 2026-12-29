package org.golenev.commondto

/**
 * Тип товара во входной поставке, правилах наценки и каталоге.
 * @property label подпись соответствующего кода в форме поставщика и карточке товара
 */
enum class ProductType(val label: String) {
    DRY_FOOD("Бакалея"),
    FROZEN_FOOD("Заморозка"),
    DRINKS_AND_ALCOHOL("Напитки и алкоголь"),
    NON_FOOD("Нон-фуд / Сопутствующие товары")
}
