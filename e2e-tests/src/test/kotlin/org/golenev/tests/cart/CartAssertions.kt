package org.golenev.tests.cart

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import org.golenev.ui.components.Cart
import org.golenev.ui.components.CartItem
import org.golenev.ui.pages.catalogPage

/** Сверяет сумму на странице с ожидаемой суммой покупки [expectedAmount] в рублях. */
internal fun Cart.shouldHaveTotal(expectedAmount: String) {
    totalText().shouldBe("Итого: $expectedAmount ₽")
}

/** Сверяет название [expectedName] и показанный расчёт [expectedDetails] в одной выбранной строке корзины. */
internal fun CartItem.shouldShow(expectedName: String, expectedDetails: String) {
    name().shouldBe(expectedName)
    details().shouldBe(expectedDetails)
}

/** Сверяет номера [firstCart] и [nextCart] и проверяет, что на странице открыта пустая корзина. */
internal fun checkNewCart(firstCart: String, nextCart: String) {
    nextCart.shouldNotBe(firstCart)
    catalogPage.cart.itemsText().shouldBe("Корзина пуста.")
    catalogPage.cart.stateText().shouldContain("Корзина открыта.")
}
