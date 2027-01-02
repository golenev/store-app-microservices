package org.golenev.restapi

import io.kotest.matchers.shouldBe
import org.golenev.ui.pages.supplierPage

/**
 * Повторно поставляет [quantity] кабелей [productId] по закупочной цене [unitPrice] с описанием [description].
 * Ждёт расчёта на складе. Появление нового остатка в магазине проверяет сценарий.
 */
internal fun restockCable(productId: String, quantity: Int, unitPrice: String, description: String) {
    supplierPage.open()
    supplierPage.newDelivery()
    supplierPage.fill(productId, quantity, unitPrice, "Кабель", description)
    supplierPage.send()
    supplierPage.awaitPosted()
    supplierPage.canGenerateProductId().shouldBe(false)
}
