package org.golenev.restapi.endpoints

import io.restassured.response.Response
import org.golenev.commondto.DeliveryReceived
import org.golenev.restapi.config.RequestSpecifications

/** Отправляет отдельные запросы к API STORE и возвращает ответы без проверки статуса. */
object StoreServiceDao {
    /** Запрашивает у STORE данные CSRF. Возвращает исходный ответ с заголовками и телом. */
    fun getCsrf(): Response = RequestSpecifications.store().get("/auth/csrf")

    /**
     * Отправляет [username] и [password] в теле запроса входа, [csrfCookie] в cookie XSRF-TOKEN,
     * а [csrfToken] в заголовке X-XSRF-TOKEN. Возвращает исходный ответ STORE, в том числе при отказе.
     */
    fun login(username: String, password: String, csrfCookie: String, csrfToken: String): Response =
        RequestSpecifications.store()
            .cookie("XSRF-TOKEN", csrfCookie)
            .header("X-XSRF-TOKEN", csrfToken)
            .body(mapOf("username" to username, "password" to password))
            .post("/auth/login")

    /** Отправляет [event] через шлюз STORE с JWT [accessToken]. Возвращает ответ о публикации или отказе. */
    internal fun publishDelivery(accessToken: String, event: DeliveryReceived): Response =
        RequestSpecifications.store(accessToken)
            .body(event)
            .post("/warehouse/technical/deliveries")

    /** Запрашивает каталог магазина [storeId] с JWT [accessToken] и возвращает исходный ответ STORE. */
    internal fun getCatalog(accessToken: String, storeId: String): Response =
        RequestSpecifications.store(accessToken)
            .get("/stores/{storeId}/catalog", storeId)

    /** Запрашивает новую корзину в [storeId] с JWT [accessToken] без тела запроса и возвращает ответ STORE. */
    internal fun createCart(accessToken: String, storeId: String): Response =
        RequestSpecifications.store(accessToken)
            .post("/stores/{storeId}/carts", storeId)

    /**
     * Задаёт итоговое количество [quantity] позиции [stockItemId] в корзине [cartId] магазина [storeId].
     * Передаёт JWT [accessToken] и ожидаемую версию [expectedCartVersion]. Возвращает исходный ответ,
     * в том числе при конфликте версий или нехватке товара.
     */
    internal fun putCartItem(
        accessToken: String,
        storeId: String,
        cartId: String,
        stockItemId: String,
        quantity: Int,
        expectedCartVersion: Long
    ): Response = RequestSpecifications.store(accessToken)
        .body(mapOf("quantity" to quantity, "expectedCartVersion" to expectedCartVersion))
        .put("/stores/{storeId}/carts/{cartId}/items/{stockItemId}", storeId, cartId, stockItemId)
}
