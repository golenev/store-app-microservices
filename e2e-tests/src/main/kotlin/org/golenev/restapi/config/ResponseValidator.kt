package org.golenev.restapi.config

import io.restassured.response.Response

/** Проверяет только HTTP-статус. Содержимое ответа оценивает сценарий. */
object ResponseValidator {
    /**
     * Возвращает [response] при совпадении с [expectedStatus].
     * При другом статусе проверка завершается до попытки разобрать тело как успешный ответ.
     */
    fun requireStatus(response: Response, expectedStatus: Int): Response {
        response.then().statusCode(expectedStatus)
        return response
    }
}
