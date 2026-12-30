package org.golenev.restapi.config

import io.restassured.RestAssured
import io.restassured.config.HttpClientConfig
import io.restassured.config.ObjectMapperConfig
import io.restassured.config.RestAssuredConfig
import io.restassured.http.ContentType
import io.restassured.specification.RequestSpecification
import org.golenev.utils.JsonUtils

/** Настройки JSON и времени ожидания для отдельных запросов к сервисам магазина. */
object BaseSpecification {
    /**
     * Создаёт новую спецификацию для [baseUri] без изменения глобальных настроек REST Assured.
     * Подключение ограничено 15 секундами, ожидание данных при чтении 30 секундами.
     * При перенаправлении вызывающий код получает первый ответ сервиса.
     */
    fun forService(baseUri: String): RequestSpecification {
        val client = HttpClientConfig.httpClientConfig()
            .setParam("http.connection.timeout", 15_000)
            .setParam("http.socket.timeout", 30_000)
        val mapper = ObjectMapperConfig.objectMapperConfig()
            .jackson2ObjectMapperFactory { _, _ -> JsonUtils.objectMapper }
        return RestAssured.given()
            .config(RestAssuredConfig.config().httpClient(client).objectMapperConfig(mapper))
            .baseUri(baseUri)
            .contentType(ContentType.JSON)
            .accept(ContentType.JSON)
            .redirects().follow(false)
    }
}
