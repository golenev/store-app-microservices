package org.golenev.restapi

import com.fasterxml.jackson.module.kotlin.readValue
import io.kotest.assertions.withClue
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotBeBlank
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.golenev.commondto.Catalog
import org.golenev.commondto.CatalogItem
import org.golenev.restapi.endpoints.StoreServiceDao
import org.golenev.utils.JsonUtils
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Ждёт приход товара [productId] в [storeId] через API с JWT [accessToken].
 * Пока остаток отличается от [expectedQuantity], повторяет только чтение каталога в течение 40 секунд.
 * После прихода сверяет [expectedUnitPrice] и возвращает номер позиции для корзины.
 */
internal fun awaitStock(
    accessToken: String,
    storeId: String,
    productId: String,
    expectedQuantity: Int,
    expectedUnitPrice: String
): String = runBlocking {
    val deadline = TimeSource.Monotonic.markNow() + 40.seconds
    var item = findCatalogItem(accessToken, storeId, productId)
    while (item?.availableQuantity != expectedQuantity && deadline.hasNotPassedNow()) {
        delay(500)
        item = findCatalogItem(accessToken, storeId, productId)
    }
    withClue("В каталоге $storeId ждём $expectedQuantity шт. товара $productId по $expectedUnitPrice ₽") {
        val stock = item.shouldNotBeNull()
        stock.availableQuantity.shouldBe(expectedQuantity)
        stock.unitPrice.shouldBe(expectedUnitPrice)
        stock.stockItemId.shouldNotBeBlank()
        stock.stockItemId
    }
}

/**
 * Читает каталог [storeId] с JWT [accessToken] и возвращает единственную позицию [productId] или null
 * до первого прихода. При отказе STORE, другом магазине или дубле товара сразу прерывает ожидание.
 */
private fun findCatalogItem(accessToken: String, storeId: String, productId: String): CatalogItem? {
    val response = StoreServiceDao.getCatalog(accessToken, storeId)
    response.statusCode.shouldBe(200)
    val catalog = JsonUtils.objectMapper.readValue<Catalog>(response.asByteArray())
    catalog.storeId.shouldBe(storeId)
    val matches = catalog.items.filter { it.productId == productId }
    withClue("В каталоге $storeId товар $productId должен встречаться не более одного раза") {
        matches.size.shouldBeLessThanOrEqual(1)
    }
    return matches.singleOrNull()
}
