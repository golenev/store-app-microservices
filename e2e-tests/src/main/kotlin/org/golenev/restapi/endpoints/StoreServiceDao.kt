package org.golenev.restapi.endpoints

import io.restassured.response.Response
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
}
