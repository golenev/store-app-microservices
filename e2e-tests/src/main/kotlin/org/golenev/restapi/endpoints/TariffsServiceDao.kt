package org.golenev.restapi.endpoints

import io.qameta.allure.Step
import io.restassured.response.Response
import org.golenev.commondto.ProductType
import org.golenev.commondto.RuleInput
import org.golenev.config.Environment
import org.golenev.restapi.config.RequestExecutor

/** REST-операции сервиса TARIFFS на заданном адресе; каждый запрос имеет собственную спецификацию и явно ожидаемый статус. */
class TariffsServiceDao : RequestExecutor(Environment.TARIFFS_URL) {
    /** Создаёт правило по явно переданному контракту; ожидаемый статус задаёт сценарий. */
    @Step("Создаём тарифное правило")
    fun createRule(body: RuleInput, expectedStatus: Int = 201): Response =
        postRequest("/tariffs/rules", baseRequest().body(body), expectedStatus)

    /** Изменяет правило. Следующий запрос наценки учитывает новые условия. */
    @Step("Изменяем тарифное правило {ruleId}")
    fun updateRule(ruleId: String, body: RuleInput, expectedStatus: Int = 200): Response =
        putRequest("/tariffs/rules/$ruleId", baseRequest().body(body), expectedStatus)

    /** Читает конкретное правило для проверки его наличия либо удаления. */
    @Step("Читаем тарифное правило {ruleId}")
    fun getRule(ruleId: String, expectedStatus: Int = 200): Response =
        getRequest("/tariffs/rules/$ruleId", baseRequest(), expectedStatus)

    /** Удаляет конкретное правило, не затрагивая правила соседних сценариев. */
    @Step("Удаляем тарифное правило {ruleId}")
    fun deleteRule(ruleId: String, expectedStatus: Int = 204): Response =
        deleteRequest("/tariffs/rules/$ruleId", baseRequest(), expectedStatus)

    /** Запрашивает наценку для типа товара, города и закупочной цены. Возвращает ответ после проверки статуса. */
    @Step("Рассчитываем наценку для типа {productType} в городе {city}")
    fun getQuote(city: String, productType: ProductType, price: String = "100.00", expectedStatus: Int = 200): Response =
        getRequest(
            url = "/tariffs/quote",
            spec = baseRequest().queryParam("productType", productType.name)
                .queryParam("purchasePrice", price)
                .queryParam("currency", "RUB")
                .queryParam("cityId", city),
            expectedStatus = expectedStatus
        )
}
