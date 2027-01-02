package org.golenev.ui.components

import com.codeborne.selenide.Condition.enabled
import com.codeborne.selenide.Condition.value
import com.codeborne.selenide.Condition.visible
import com.codeborne.selenide.SelenideElement
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.string.shouldNotBeBlank
import org.golenev.ui.allure.name

/** Карточка [productId]. Все поля ищутся внутри [root] заново при каждой перерисовке каталога. */
class ProductCard(private val root: SelenideElement, private val productId: String) {
    private val stock = root.find(".stock").name("Остаток товара $productId")
    private val price = root.find(".price").name("Цена товара $productId")
    private val input = root.find("input[name='quantity']").name("Количество продукта $productId в своей корзине")
    private val addButton = root.find("button[type='submit']").name("Положить продукт $productId в корзину")

    /** Возвращает номер позиции [productId] в каталоге, чтобы сверить его с номером в сообщении о покупке. */
    fun stockItemId(): String = withClue("В карточке товара $productId нет номера позиции") {
        val id = root.shouldBe(visible).find("form").getAttribute("data-stock").shouldNotBeNull()
        id.shouldNotBeBlank()
        id
    }

    /** Возвращает видимую подпись категории товара. */
    fun typeLabel(): String = root.find(".product-type").name("Тип товара $productId").shouldBe(visible).text

    /** Возвращает, видна ли карточка в уже загруженном каталоге, без ожидания и обновления страницы. */
    fun isVisible(): Boolean = root.isDisplayed

    /** Задаёт итоговое количество [quantity] и нажимает кнопку в этой карточке. */
    fun add(quantity: Int) {
        root.shouldBe(visible)
        input.shouldBe(enabled).setValue(quantity.toString()).shouldHave(value(quantity.toString()))
        addButton.shouldBe(enabled).click()
    }

    /** Возвращает текст остатка в видимой карточке, включая нулевой остаток. */
    fun stockText(): String = stock.shouldBe(visible).text

    /** Читает показанную покупателю цену единицы товара вместе с обозначением валюты. */
    fun priceText(): String = price.shouldBe(visible).text

    /** Возвращает доступность поля количества. Отсутствие поля считается ошибкой страницы. */
    fun canEditQuantity(): Boolean = input.shouldBe(visible).isEnabled

    /** Возвращает доступность кнопки покупки. Скрытая кнопка не считается отключённой. */
    fun canAdd(): Boolean = addButton.shouldBe(visible).isEnabled
}
