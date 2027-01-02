package org.golenev.commondto

/**
 * Ответ STORE на создание или изменение корзины [cartId]. При следующей правке
 * клиент передаёт полученную [version]. До оформления [submissionId] отсутствует.
 */
internal data class CartResponse(
    val storeId: String,
    val cartId: String,
    val version: Long,
    val state: String,
    val items: List<CartLine>,
    val totalAmount: String,
    val currency: String,
    val submissionId: String? = null
)
