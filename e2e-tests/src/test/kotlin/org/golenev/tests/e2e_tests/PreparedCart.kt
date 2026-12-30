package org.golenev.tests.e2e_tests

/**
 * Номера после первой поставки и добавления товара в корзину.
 * [productId] задаёт поставщик, [stockItemId] читаем в карточке, [cartId] берём из ответа на создание корзины.
 */
internal data class PreparedCart(val productId: String, val stockItemId: String, val cartId: String)
