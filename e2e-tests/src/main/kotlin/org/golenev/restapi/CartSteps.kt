package org.golenev.restapi

import org.golenev.ui.config.captureNewCartId
import org.golenev.ui.pages.catalogPage

/** Открывает новую корзину в магазине [storeId] и возвращает её номер из ответа браузеру. */
internal fun openNewCart(storeId: String): String =
    captureNewCartId(storeId) { catalogPage.startNewCart() }
