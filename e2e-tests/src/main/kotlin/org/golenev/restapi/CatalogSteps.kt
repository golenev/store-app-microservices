package org.golenev.restapi

import com.fasterxml.jackson.module.kotlin.readValue
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.awaitility.Awaitility.await
import org.awaitility.core.ConditionTimeoutException
import org.golenev.commondto.Catalog
import org.golenev.restapi.endpoints.StoreServiceDao
import org.golenev.utils.JsonUtils
import java.time.Duration

/**
 * Читает каталог [storeId] с JWT [accessToken], пока остаток [productId] не превысит [previousQuantity].
 * Первый запрос выполняет сразу. Если остаток ещё не вырос, повторяет запрос через 500 мс.
 * Возвращает номер позиции для добавления в корзину. При отказе STORE или отсутствии прихода
 * за 40 секунд прерывает подготовку. Точную цену и количество покупатель увидит на витрине.
 */
internal fun awaitStockIncrease(
    accessToken: String,
    storeId: String,
    productId: String,
    previousQuantity: Int
): String {
    val item = try {
        await()
            .pollInSameThread()
            .pollDelay(Duration.ZERO)
            .pollInterval(Duration.ofMillis(500))
            .atMost(Duration.ofSeconds(40))
            .until({
                val response = StoreServiceDao.getCatalog(accessToken, storeId)
                response.statusCode.shouldBe(200)
                val catalog = JsonUtils.objectMapper.readValue<Catalog>(response.asByteArray())
                catalog.items.firstOrNull {
                    it.productId == productId && it.availableQuantity > previousQuantity
                }
            }, { it != null })
    } catch (_: ConditionTimeoutException) {
        null
    }
    return withClue("В $storeId за 40 секунд не вырос остаток товара $productId. До поставки было $previousQuantity шт.") {
        item.shouldNotBeNull().stockItemId
    }
}
