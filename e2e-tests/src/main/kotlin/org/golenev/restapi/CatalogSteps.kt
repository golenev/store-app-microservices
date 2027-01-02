package org.golenev.restapi

import com.fasterxml.jackson.module.kotlin.readValue
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.golenev.commondto.Catalog
import org.golenev.commondto.CatalogItem
import org.golenev.restapi.endpoints.StoreServiceDao
import org.golenev.utils.JsonUtils

/**
 * Читает каталог [storeId] с JWT [accessToken], пока остаток [productId] не превысит [previousQuantity].
 * Возвращает номер позиции для добавления в корзину. При отказе STORE или отсутствии прихода
 * за 40 секунд прерывает подготовку. Точную цену и количество покупатель увидит на витрине.
 */
internal fun awaitStockIncrease(
    accessToken: String,
    storeId: String,
    productId: String,
    previousQuantity: Int
): String = runBlocking {
    val item = withTimeoutOrNull(40_000) {
        var received: CatalogItem?
        do {
            val response = StoreServiceDao.getCatalog(accessToken, storeId)
            response.statusCode.shouldBe(200)
            val catalog = JsonUtils.objectMapper.readValue<Catalog>(response.asByteArray())
            received = catalog.items.firstOrNull {
                it.productId == productId && it.availableQuantity > previousQuantity
            }
            if (received == null) delay(500)
        } while (received == null)
        received
    }
    withClue("В $storeId за 40 секунд не вырос остаток товара $productId. До поставки было $previousQuantity шт.") {
        item.shouldNotBeNull().stockItemId
    }
}
