package org.golenev.tests.catalog

import io.kotest.matchers.shouldBe
import org.golenev.commondto.ProductType
import org.golenev.ui.pages.catalogPage

/** Проверяет, что в карточке товара [productId] покупатель видит категорию [productType]. */
internal fun checkProductType(productId: String, productType: ProductType) {
    catalogPage.card(productId).typeLabel().shouldBe(productType.label)
}

/** Проверяет, что при нулевом остатке нельзя выбрать количество и положить товар [productId] в открытую корзину. */
internal fun checkSoldOut(productId: String) {
    val card = catalogPage.card(productId)
    card.stockText().shouldBe("Доступно: 0")
    card.canEditQuantity().shouldBe(false)
    card.canAdd().shouldBe(false)
}
