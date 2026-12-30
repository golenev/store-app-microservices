package org.golenev.restapi.config

import io.restassured.response.Response

/** Выводит HTTP-ответ в журнал и проверяет, что его статус совпадает с [expectedStatus]. */
class ResponseValidator(private val expectedStatus: Int) {
    /** Проверяет статус исходного ответа; при несовпадении Rest Assured завершает тест с диагностикой. */
    fun validate(response: Response) {
        response.then().log().all().statusCode(expectedStatus)
    }
}
