package org.golenev.commondto

/**
 * Позиция каталога STORE. По [productId] из поставки находим [stockItemId] для корзины.
 * [availableQuantity] и [unitPrice] относятся ко всему остатку товара в магазине.
 */
internal data class CatalogItem(
    val stockItemId: String,
    val productId: String,
    val productType: ProductType,
    val shortName: String,
    val description: String,
    val unitPrice: String,
    val currency: String,
    val availableQuantity: Int
)
