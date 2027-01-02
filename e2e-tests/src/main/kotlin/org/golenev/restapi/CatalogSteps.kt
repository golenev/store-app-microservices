package org.golenev.restapi

import com.fasterxml.jackson.module.kotlin.readValue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.restassured.response.Response
import org.golenev.commondto.Catalog
import org.golenev.restapi.endpoints.StoreServiceDao
import org.golenev.utils.JsonUtils
import org.golenev.utils.untilAsserted

/**
 * Читает каталог [storeId] с JWT [accessToken], пока остаток [productId] не превысит [previousQuantity].
 * Возвращает номер позиции из того же ответа. При отказе STORE выходит из ожидания
 * и проверяет статус вне [untilAsserted], чтобы не повторять запрос при ошибке HTTP.
 * Точную цену и количество покупатель увидит на витрине.
 */
internal fun awaitStockIncrease(
    accessToken: String,
    storeId: String,
    productId: String,
    previousQuantity: Int
): String {
    lateinit var response: Response
    lateinit var stockItemId: String
    untilAsserted("В $storeId не вырос остаток товара $productId. До поставки было $previousQuantity шт.") {
        response = StoreServiceDao.getCatalog(accessToken, storeId)
        if (response.statusCode != 200) return@untilAsserted

        val catalog = JsonUtils.objectMapper.readValue<Catalog>(response.asByteArray())
        stockItemId = catalog.items.firstOrNull {
            it.productId == productId && it.availableQuantity > previousQuantity
        }.shouldNotBeNull().stockItemId
    }
    response.statusCode.shouldBe(200)
    return stockItemId
}
