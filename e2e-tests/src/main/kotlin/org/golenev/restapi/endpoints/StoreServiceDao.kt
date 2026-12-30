package org.golenev.restapi.endpoints

import io.restassured.http.Method
import io.restassured.response.Response
import org.golenev.commondto.Submission
import org.golenev.config.Environment
import org.golenev.restapi.config.RequestExecutor
import org.golenev.restapi.config.ResponseValidator

/** Читает заявки STORE по [baseUri]. Вызовы не создают корзин и не оформляют покупки. */
class StoreServiceDao(baseUri: String = Environment.STORE_URL, private val accessToken: String? = null) {
    private val http = RequestExecutor(baseUri)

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
