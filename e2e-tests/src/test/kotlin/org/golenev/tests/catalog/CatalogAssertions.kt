package org.golenev.tests.catalog

import io.kotest.matchers.shouldBe
import org.golenev.commondto.ProductType
import org.golenev.ui.components.ProductCard
import org.golenev.ui.pages.catalogPage

/** Проверяет, что в карточке товара покупатель видит категорию [productType]. */
internal fun ProductCard.shouldShowType(productType: ProductType) {
    typeLabel().shouldBe(productType.label)
}

/**
 * После прихода в STORE сверяет номер позиции [stockItemId], остаток [quantity] и цену [unitPrice]
 * в карточке [productId]. Читает уже загруженную витрину без повторных обновлений страницы.
 */
internal fun checkCatalogItem(productId: String, stockItemId: String, quantity: Int, unitPrice: String) {
    val card = catalogPage.card(productId)
    card.stockItemId().shouldBe(stockItemId)
    card.shouldShowStock(quantity, unitPrice)
}

/** Сверяет остаток [quantity] и цену [unitPrice] в видимой карточке без обновления каталога. */
internal fun ProductCard.shouldShowStock(quantity: Int, unitPrice: String) {
    stockText().shouldBe("Доступно: $quantity")
    priceText().shouldBe("$unitPrice ₽")
}

/** Проверяет, что при нулевом остатке нельзя выбрать количество и положить товар [productId] в открытую корзину. */
internal fun checkSoldOut(productId: String) {
    val card = catalogPage.card(productId)
    card.stockText().shouldBe("Доступно: 0")
    card.canEditQuantity().shouldBe(false)
    card.canAdd().shouldBe(false)
}
