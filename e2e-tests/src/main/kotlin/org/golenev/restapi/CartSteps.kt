package org.golenev.restapi

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.golenev.commondto.PreparedCart
import org.golenev.ui.config.captureNewCartId
import org.golenev.ui.pages.catalogPage
import org.golenev.ui.pages.supplierPage
import org.golenev.utils.step
import java.util.UUID

/**
 * Поставляет пять единиц нового товара по 100 рублей через форму и ждёт цену 120 рублей в каталоге STORE.
 * Добавляет [quantity] единиц в корзину и возвращает UUID товара. Остаток до оформления сохраняется.
 * В карточке товара [productId] указывает [quantity] и сверяет цену в корзине с [expectedUnitPrice].
 * Вместе с UUID возвращает номера позиции каталога и новой корзины для проверки покупки.
 * Номер корзины читаем из ответа магазина [storeId] в этом браузере.
 */
internal fun prepareCartTemplate(storeId: String, quantity: Int): PreparedCart {
    val productId = UUID.randomUUID().toString()
    val expectedUnitPrice = "120.00"
    step("Поставляем в магазин $storeId пять кабелей $productId по 100 ₽") {
        supplierPage.open()
        supplierPage.fill(productId, 5, "100.00", "Кабель", "Первая поставка")
        supplierPage.send()
        supplierPage.awaitPosted()
        supplierPage.canGenerateProductId().shouldBe(false)
    }
    val cartId = step("Открываем каталог и запоминаем номер новой корзины") {
        captureNewCartId(storeId) { catalogPage.open() }
    }
    val stockItemId = step("Проверяем, что в наличии пять кабелей по 120 ₽") {
        catalogPage.awaitProduct(productId, 5, expectedUnitPrice).stockItemId()
    }
    step("Добавляем в корзину кабель $productId, количество $quantity шт.") {
        catalogPage.card(productId).add(quantity)
    }
    step("Проверяем количество и цену кабелей в корзине и прежний остаток на витрине") {
        val cart = catalogPage.cart
        cart.awaitReadyToSubmit()
        val item = cart.item(stockItemId)
        item.name().shouldBe("Кабель")
        item.details().shouldStartWith("$quantity × $expectedUnitPrice ₽")
        catalogPage.awaitProduct(productId, 5, expectedUnitPrice)
    }
    return PreparedCart(productId, stockItemId, cartId)
}

/** Открывает новую корзину в магазине [storeId] и возвращает её номер из ответа браузеру. */
internal fun openNewCart(storeId: String): String =
    captureNewCartId(storeId) { catalogPage.startNewCart() }
