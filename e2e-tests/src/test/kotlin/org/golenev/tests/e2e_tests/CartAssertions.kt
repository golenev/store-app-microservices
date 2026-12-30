package org.golenev.tests.e2e_tests

import io.kotest.matchers.shouldBe
import org.golenev.ui.components.Cart
import org.golenev.ui.components.CartItem

/** Сверяет сумму на странице с ожидаемой суммой покупки [expectedAmount] в рублях. */
internal fun Cart.shouldHaveTotal(expectedAmount: String) {
    totalText().shouldBe("Итого: $expectedAmount ₽")
}

/** Сверяет название [expectedName] и показанный расчёт [expectedDetails] в одной выбранной строке корзины. */
internal fun CartItem.shouldShow(expectedName: String, expectedDetails: String) {
    name().shouldBe(expectedName)
    details().shouldBe(expectedDetails)
}
