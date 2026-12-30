package org.golenev.ui.components

import com.codeborne.selenide.Condition.visible
import com.codeborne.selenide.SelenideElement
import org.golenev.ui.allure.name

/** Одна строка [root] в корзине. Номер [stockItemId] связывает её с карточкой в каталоге. */
class CartItem(private val root: SelenideElement, private val stockItemId: String) {
    /** Возвращает название в выбранной строке независимо от порядка товаров в корзине. */
    fun name(): String = root.find("h3").name("Название позиции $stockItemId").shouldBe(visible).text

    /** Читает показанные количество, цену и сумму строки без пересчёта по данным каталога. */
    fun details(): String = root.find("p").name("Расчёт по позиции $stockItemId").shouldBe(visible).text
}
