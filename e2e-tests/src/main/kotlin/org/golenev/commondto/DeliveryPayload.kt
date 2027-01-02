package org.golenev.commondto

import java.util.UUID

/** Строки [items] одной поставки. Даже для пополнения прежнего товара нужен новый [deliveryId]. */
internal data class DeliveryPayload(
    val items: List<DeliveryLine>,
    val deliveryId: String = "D-${UUID.randomUUID()}"
)
