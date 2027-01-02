package org.golenev.commondto

/**
 * Строка первой поставки [firstDelivery] сохраняет UUID и категорию товара для пополнений.
 * [stockItemId] берём из каталога STORE, [cartId] из ответа на создание корзины.
 */
internal data class PreparedCart(val firstDelivery: DeliveryLine, val stockItemId: String, val cartId: String)
