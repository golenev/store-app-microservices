package org.golenev.restapi

import com.codeborne.selenide.Selenide.executeJavaScript
import com.fasterxml.jackson.module.kotlin.readValue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotBeBlank
import org.golenev.commondto.CartResponse
import org.golenev.restapi.endpoints.StoreServiceDao
import org.golenev.ui.config.captureNewCartId
import org.golenev.ui.pages.catalogPage
import org.golenev.utils.JsonUtils

/**
 * Создаёт через REST отдельную корзину в [storeId] с JWT [accessToken] и возвращает её номер.
 * Для добавления [quantity] единиц позиции [stockItemId] передаёт версию из ответа на создание.
 * При отказе STORE не повторяет запись и не передаёт корзину браузеру.
 */
internal fun createCartWithItem(accessToken: String, storeId: String, stockItemId: String, quantity: Int): String {
    val created = StoreServiceDao.createCart(accessToken, storeId)
    created.statusCode.shouldBe(201)
    val cart = JsonUtils.objectMapper.readValue<CartResponse>(created.asByteArray())
    cart.storeId.shouldBe(storeId)
    cart.cartId.shouldNotBeBlank()
    cart.state.shouldBe("OPEN")
    cart.version.shouldBe(0L)
    cart.items.shouldBeEmpty()

    val updated = StoreServiceDao.putCartItem(
        accessToken, storeId, cart.cartId, stockItemId, quantity, expectedCartVersion = cart.version
    )
    updated.statusCode.shouldBe(200)
    val filled = JsonUtils.objectMapper.readValue<CartResponse>(updated.asByteArray())
    filled.storeId.shouldBe(storeId)
    filled.cartId.shouldBe(cart.cartId)
    filled.state.shouldBe("OPEN")
    filled.version.shouldBe(cart.version + 1)
    filled.items.shouldHaveSize(1)
    val item = filled.items.single()
    item.stockItemId.shouldBe(stockItemId)
    item.quantity.shouldBe(quantity)
    return cart.cartId
}

/**
 * В текущей вкладке STORE выбирает магазин [storeId] и подготовленную корзину [cartId] до открытия каталога.
 * Состав и цены страница запрашивает у STORE. Вызываем только при первом открытии, чтобы при перезагрузке
 * сохранить ключ оформления и результат покупки, записанные самой страницей.
 */
internal fun openPreparedCart(storeId: String, cartId: String) {
    executeJavaScript<Unit>(
        """
        sessionStorage.setItem('shop:v1:store', JSON.stringify(arguments[0]));
        sessionStorage.setItem('shop:v1:cart:' + arguments[0],
            JSON.stringify({ cartId: arguments[1], operation: null, submission: null }));
        """.trimIndent(),
        storeId, cartId
    )
    catalogPage.open()
    catalogPage.cart.awaitReadyToSubmit()
}

/** Открывает новую корзину в магазине [storeId] и возвращает её номер из ответа браузеру. */
internal fun openNewCart(storeId: String): String =
    captureNewCartId(storeId) { catalogPage.startNewCart() }
