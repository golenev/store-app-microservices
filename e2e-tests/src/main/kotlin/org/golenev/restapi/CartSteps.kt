package org.golenev.restapi

import com.codeborne.selenide.Selenide.executeJavaScript
import com.fasterxml.jackson.module.kotlin.readValue
import io.kotest.matchers.nulls.shouldNotBeNull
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
 * При отказе STORE или отсутствии номера или версии прерывает подготовку без повторной записи.
 */
internal fun createCartWithItem(accessToken: String, storeId: String, stockItemId: String, quantity: Int): String {
    val created = StoreServiceDao.createCart(accessToken, storeId)
    created.statusCode.shouldBe(201)
    val cart = JsonUtils.objectMapper.readValue<CartResponse>(created.asByteArray())
    val cartId = cart.cartId.shouldNotBeNull()
    cartId.shouldNotBeBlank()
    val version = cart.version.shouldNotBeNull()

    val updated = StoreServiceDao.putCartItem(
        accessToken, storeId, cartId, stockItemId, quantity, expectedCartVersion = version
    )
    updated.statusCode.shouldBe(200)
    return cartId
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
