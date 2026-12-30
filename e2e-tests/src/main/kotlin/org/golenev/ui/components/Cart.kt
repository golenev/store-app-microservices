package org.golenev.ui.components

import com.codeborne.selenide.Condition.attribute
import com.codeborne.selenide.Condition.enabled
import com.codeborne.selenide.Condition.text
import com.codeborne.selenide.Condition.visible
import com.codeborne.selenide.SelenideElement
import org.golenev.ui.allure.name
import java.time.Duration

/** Работает с блоком [root] открытой или уже оформленной корзины на странице каталога. */
class Cart(root: SelenideElement) {
    private val items = root.find("#cart-items").name("Состав корзины")
    private val state = root.find("#cart-state").name("Состояние корзины")
    private val total = root.find("#cart-total").name("Серверная сумма корзины")
    private val submit = root.find("#submit").name("Оформить заявку")
    private val operation = root.find("#operation").name("Статус принятия и передачи заявки")

    /** Находит строку по номеру позиции [stockItemId] из формы товара. */
    fun item(stockItemId: String): CartItem {
        val row = items.findAll(".cart-item").findBy(attribute("data-stock", stockItemId))
        return CartItem(row.name("Строка корзины $stockItemId"), stockItemId)
    }

    /** Ждёт завершения изменения состава и разблокировки кнопки оформления. */
    fun awaitReadyToSubmit() {
        submit.shouldBe(visible, enabled)
    }

    /** Возвращает текст блока с товарами или сообщение о пустой корзине. */
    fun itemsText(): String = items.shouldBe(visible).text

    /** Возвращает подпись состояния текущей корзины. */
    fun stateText(): String = state.shouldBe(visible).text

    /** Читает итоговую строку с суммой, показанной покупателю. */
    fun totalText(): String = total.shouldBe(visible).text

    /** Нажимает «Оформить заявку». Что увидит покупатель после нажатия, проверяет сам сценарий. */
    fun submit() {
        submit.shouldBe(visible, enabled).click()
    }

    /** Ждёт на странице статус PUBLISHED. Он означает, что магазин отправил заявку в Kafka. */
    fun awaitPublished() {
        operation.shouldHave(text("PUBLISHED — заявка передана в Kafka."), Duration.ofSeconds(40))
    }

    /** Проверяет, что покупатель видит сообщение «Результат оформления неизвестен» до обновления страницы. */
    fun awaitUnknownOutcome() {
        operation.shouldHave(text("Результат оформления неизвестен"))
    }

    /** Читает сообщение об оформлении вместе с номером заявки, если магазин подтвердил покупку. */
    fun operationText(): String = operation.shouldBe(visible).text
}
