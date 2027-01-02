package org.golenev.commondto

import com.fasterxml.jackson.annotation.JsonIgnoreProperties

/**
 * По [productId] из поставки находим [stockItemId] для корзины.
 * Рост [availableQuantity] показывает, что STORE применил приход.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
internal data class CatalogItem(
    val stockItemId: String,
    val productId: String,
    val availableQuantity: Int
)
