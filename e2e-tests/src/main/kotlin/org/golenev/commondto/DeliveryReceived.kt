package org.golenev.commondto

import java.time.Instant
import java.util.UUID

/**
 * Событие поставки в магазин [storeId]. Идентификатор события и время отправки
 * создаются один раз для всего содержимого [payload].
 */
internal data class DeliveryReceived(
    val storeId: String,
    val payload: DeliveryPayload,
    val eventId: String = UUID.randomUUID().toString(),
    val eventType: String = "DeliveryReceived",
    val schemaVersion: Int = 1,
    val occurredAt: String = Instant.now().toString()
)
