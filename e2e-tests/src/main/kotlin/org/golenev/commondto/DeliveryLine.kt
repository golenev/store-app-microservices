package org.golenev.commondto

/**
 * Строка поставки [lineId] с количеством [quantity] и закупочной ценой единицы [purchasePrice].
 * При пополнении сохраняем код товара [productId] и категорию [productType].
 */
internal data class DeliveryLine(
    val lineId: String,
    val productId: String,
    val productType: ProductType,
    val shortName: String,
    val description: String,
    val quantity: Int,
    val purchasePrice: String,
    val currency: String = "RUB"
)
