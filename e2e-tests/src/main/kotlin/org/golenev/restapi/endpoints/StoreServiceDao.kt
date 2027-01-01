package org.golenev.restapi.endpoints

import io.restassured.http.Cookie
import org.golenev.restapi.config.RequestSpecifications

/** Выполняет вход через API STORE. Данные сеанса между вызовами не сохраняет. */
object StoreServiceDao {
    /**
     * Получает новую cookie SHOP_ACCESS для [username] и [password]. Для каждой попытки входа
     * запрашивает у STORE пару из cookie и токена CSRF. При отказе останавливается на проверке статуса.
     */
    fun login(username: String, password: String): Cookie {
        val csrf = RequestSpecifications.store().get("/auth/csrf")
        csrf.then().statusCode(200)
        val csrfCookie = checkNotNull(csrf.cookie("XSRF-TOKEN")) { "STORE не вернул cookie XSRF-TOKEN" }
        val csrfToken = checkNotNull(csrf.jsonPath().getString("token")) { "STORE не вернул токен CSRF" }

        val response = RequestSpecifications.store()
            .cookie("XSRF-TOKEN", csrfCookie)
            .header("X-XSRF-TOKEN", csrfToken)
            .body(mapOf("username" to username, "password" to password))
            .post("/auth/login")
        response.then().statusCode(204)
        val access = response.detailedCookie("SHOP_ACCESS")
        check(access != null && !access.value.isNullOrBlank()) { "STORE не вернул cookie SHOP_ACCESS после входа" }
        return access
    }
}
