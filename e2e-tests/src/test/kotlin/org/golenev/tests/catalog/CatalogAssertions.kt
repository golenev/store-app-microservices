package org.golenev.tests.catalog

import io.kotest.matchers.shouldBe
import org.golenev.commondto.ProductType
import org.golenev.ui.pages.catalogPage

/** Проверяет, что в карточке товара [productId] покупатель видит категорию [productType]. */
internal fun checkProductType(productId: String, productType: ProductType) {
    catalogPage.card(productId).typeLabel().shouldBe(productType.label)
}

/**
 * После прихода в STORE сверяет номер позиции [stockItemId], остаток [quantity] и цену [unitPrice]
 * в карточке [productId]. Читает уже загруженную витрину без повторных обновлений страницы.
 */
internal fun checkCatalogItem(productId: String, stockItemId: String, quantity: Int, unitPrice: String) {
    val card = catalogPage.card(productId)
    card.stockItemId().shouldBe(stockItemId)
    card.stockText().shouldBe("Доступно: $quantity")
    card.priceText().shouldBe("$unitPrice ₽")
}

/** Проверяет, что при нулевом остатке нельзя выбрать количество и положить товар [productId] в открытую корзину. */
internal fun checkSoldOut(productId: String) {
    val card = catalogPage.card(productId)
    card.stockText().shouldBe("Доступно: 0")
    card.canEditQuantity().shouldBe(false)
    card.canAdd().shouldBe(false)
}
