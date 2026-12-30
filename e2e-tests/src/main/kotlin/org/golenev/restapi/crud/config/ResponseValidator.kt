package org.golenev.restapi.crud.config

import io.restassured.response.Response

/**
 * Записывает ответ TARIFFS в журнал и сверяет HTTP-статус с [expectedStatus].
 * Сценарий может ожидать как успешную операцию, так и отказ, например HTTP 404 для неизвестного UUID.
 */
class ResponseValidator(private val expectedStatus: Int) {
    /** Проверяет ожидаемый статус исходного Response средствами Rest Assured и выводит ответ в журнал. */
    fun validate(response: Response) {
        response.then()
            .log().all()
            .statusCode(expectedStatus)
    }
}
