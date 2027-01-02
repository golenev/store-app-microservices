package org.golenev.restapi.config

import io.restassured.RestAssured
import io.restassured.config.HttpClientConfig
import io.restassured.config.ObjectMapperConfig
import io.restassured.config.RestAssuredConfig
import io.restassured.http.ContentType
import io.restassured.specification.RequestSpecification
import org.golenev.config.Environment
import org.golenev.utils.JsonUtils

/** Настройки JSON и времени ожидания для отдельных запросов к сервисам магазина. */
object RequestSpecifications {
    /**
     * Создаёт новую спецификацию для [Environment.STORE_URL] без изменения глобальных настроек REST Assured.
     * Заголовки, cookie и тело, которые добавил DAO, не переносятся в следующий запрос.
     * Подключение ограничено 15 секундами, ожидание данных при чтении 30 секундами.
     * При перенаправлении вызывающий код получает первый ответ сервиса.
     */
    fun store(): RequestSpecification {
        val client = HttpClientConfig.httpClientConfig()
            .setParam("http.connection.timeout", 15_000)
            .setParam("http.socket.timeout", 30_000)
        val mapper = ObjectMapperConfig.objectMapperConfig()
            .jackson2ObjectMapperFactory { _, _ -> JsonUtils.objectMapper }
        return RestAssured.given()
            .config(RestAssuredConfig.config().httpClient(client).objectMapperConfig(mapper))
            .baseUri(Environment.STORE_URL)
            .contentType(ContentType.JSON)
            .accept(ContentType.JSON)
            .redirects().follow(false)
    }

    /** Передаёт JWT [accessToken] текущего сценария в заголовке одного запроса к STORE без cookie браузера. */
    internal fun store(accessToken: String): RequestSpecification =
        store().header("Authorization", "Bearer $accessToken")
}
