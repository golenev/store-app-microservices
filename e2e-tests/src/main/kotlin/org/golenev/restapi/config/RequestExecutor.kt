package org.golenev.restapi.config

import io.restassured.http.Method
import io.restassured.response.Response
import io.restassured.specification.RequestSpecification

/** Отправляет запросы одному сервису по адресу [baseUri]. Между вызовами сохраняется только адрес. */
class RequestExecutor(private val baseUri: String) {
    /**
     * Готовит запрос методом [method] к пути [path]. Блок [configure] задаёт параметры, заголовки и тело.
     * Возвращает исходный ответ независимо от статуса. Ошибки соединения передаёт вызывающему коду.
     */
    fun execute(method: Method, path: String, configure: RequestSpecification.() -> Unit = {}): Response =
        BaseSpecification.forService(baseUri).apply(configure).request(method, path)
}
