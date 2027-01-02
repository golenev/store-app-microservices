package org.golenev.restapi

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.golenev.commondto.DeliveryLine
import org.golenev.commondto.DeliveryPayload
import org.golenev.commondto.DeliveryReceived
import org.golenev.commondto.PublicationStatus
import org.golenev.restapi.endpoints.StoreServiceDao

/**
 * Через API STORE с JWT [accessToken] отправляет в [storeId] поставку с одной строкой [line].
 * Для каждого вызова создаёт новые идентификаторы поставки и события.
 * Проверяет подтверждение публикации именно этого события. Приход в STORE ждём отдельно.
 */
internal fun publishDelivery(accessToken: String, storeId: String, line: DeliveryLine) {
    val event = DeliveryReceived(storeId, DeliveryPayload(listOf(line)))
    val response = StoreServiceDao.publishDelivery(accessToken, event)
    withClue("Публикация поставки ${event.payload.deliveryId} в магазин $storeId") {
        response.statusCode.shouldBe(202)
        val published = response.jsonPath()
        published.getString("eventId").shouldBe(event.eventId)
        published.getString("deliveryId").shouldBe(event.payload.deliveryId)
        published.getString("storeId").shouldBe(storeId)
        published.getString("publicationStatus").shouldBe(PublicationStatus.PUBLISHED.name)
    }
}
