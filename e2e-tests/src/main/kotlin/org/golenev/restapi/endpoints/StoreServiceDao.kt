package org.golenev.restapi.endpoints

import io.restassured.http.Cookie
import io.restassured.http.Method
import io.restassured.response.Response
import org.golenev.commondto.Submission
import org.golenev.config.Environment
import org.golenev.restapi.config.RequestExecutor
import org.golenev.restapi.config.ResponseValidator

/** Выполняет вход и читает заявки STORE по [baseUri]. Вызовы не создают корзин и не оформляют покупки. */
class StoreServiceDao(baseUri: String = Environment.STORE_URL, private val accessToken: String? = null) {
    private val http = RequestExecutor(baseUri)

    /**
     * Получает новую cookie SHOP_ACCESS для [username] и [password]. Для каждой попытки входа
     * запрашивает у STORE пару из cookie и токена CSRF. При отказе останавливается на проверке статуса.
     */
    fun login(username: String, password: String): Cookie {
        val csrf = ResponseValidator.requireStatus(http.execute(Method.GET, "/auth/csrf"), 200)
        val csrfCookie = checkNotNull(csrf.cookie("XSRF-TOKEN")) { "STORE не вернул cookie XSRF-TOKEN" }
        val csrfToken = checkNotNull(csrf.jsonPath().getString("token")) { "STORE не вернул токен CSRF" }

        val response = http.execute(Method.POST, "/auth/login") {
            cookie("XSRF-TOKEN", csrfCookie)
            header("X-XSRF-TOKEN", csrfToken)
            body(mapOf("username" to username, "password" to password))
        }
        val access = ResponseValidator.requireStatus(response, 204).detailedCookie("SHOP_ACCESS")
        check(access != null && !access.value.isNullOrBlank()) { "STORE не вернул cookie SHOP_ACCESS после входа" }
        return access
    }

    /** Возвращает ответ о заявке [submissionId] магазина [storeId] вместе со статусом и заголовками. */
    /** Передаёт JWT, если он задан. Без токена можно проверить отказ во входе. */
    fun submissionResponse(storeId: String, submissionId: String): Response =
        http.execute(Method.GET, "/stores/{storeId}/submissions/{submissionId}") {
            if (accessToken != null) header("Authorization", "Bearer $accessToken")
            pathParam("storeId", storeId)
            pathParam("submissionId", submissionId)
        }

    /** Читает заявку [submissionId] магазина [storeId] как [Submission]. Ожидает HTTP 200 и корректный JSON. */
    fun submission(storeId: String, submissionId: String): Submission {
        val response = submissionResponse(storeId, submissionId)
        return ResponseValidator.requireStatus(response, 200).`as`(Submission::class.java)
    }
}
