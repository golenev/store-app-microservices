package org.golenev.commondto

import com.fasterxml.jackson.annotation.JsonIgnoreProperties

/** Номер и версия из ответа на создание корзины. Оба значения нужны для добавления позиции. */
@JsonIgnoreProperties(ignoreUnknown = true)
internal data class CartResponse(
    val cartId: String?,
    val version: Long?
)
