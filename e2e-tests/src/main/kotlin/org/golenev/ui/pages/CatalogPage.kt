package org.golenev.ui.pages

import com.codeborne.selenide.Condition.*
import com.codeborne.selenide.Selenide
import com.codeborne.selenide.SelenideWait
import com.codeborne.selenide.Selenide.`$`
import com.codeborne.selenide.WebDriverRunner
import io.kotest.matchers.nulls.shouldNotBeNull
import io.qameta.allure.Step
import org.golenev.commondto.ProductType
import org.golenev.ui.allure.name
import java.time.Duration

/** Страница каталога и корзины хранит приватные CSS-локаторы. Сценарий вызывает действия и проверки, не получая DOM-элементы. */
class CatalogPage {
    private val cards = Selenide.`$$`("[data-product-id]").name("Карточки товаров каталога")
    private val newCart = `$`("#new-cart").name("Начать новую корзину")
    private val refresh = `$`("#refresh").name("Обновить каталог и корзину")
    private val submit = `$`("#submit").name("Оформить заявку")
    private val total = `$`("#cart-total").name("Серверная сумма корзины")
    private val cartItems = `$`("#cart-items").name("Состав корзины")
    private val cartState = `$`("#cart-state").name("Состояние корзины")
    private val operation = `$`("#operation").name("Статус принятия и передачи заявки")

    /** Открывает каталог и ждёт, пока покупатель сможет создать корзину. */
    @Step("Открываем каталог и ждём, пока можно будет создать корзину")
    fun open() {
        Selenide.open("/products.html")
        newCart.shouldBe(visible, enabled)
    }

    /** Начинает новую покупку в том же магазине и проверяет, что корзина открыта и пуста. */
    @Step("Начинаем новую покупку в том же магазине")
    fun startNewCart() {
        newCart.shouldBe(visible, enabled).click()
        cartItems.shouldHave(exactText("Корзина пуста."))
        cartState.shouldHave(text("Корзина открыта."))
        newCart.shouldBe(enabled)
    }

    /** Проверяет, что при нулевом остатке нельзя выбрать количество и положить товар [productId] в открытую корзину. */
    @Step("Проверяем, что распроданный товар {productId} нельзя добавить в корзину")
    fun checkSoldOut(productId: String) {
        val card = cards.findBy(attribute("data-product-id", productId))
        card.find(".stock").shouldHave(exactText("Доступно: 0"))
        card.find("input[name='quantity']").shouldBe(visible, disabled)
        card.find("button[type='submit']").shouldBe(visible, disabled)
    }

    /** В карточке товара [productId] указывает [quantity] и сверяет цену в корзине с [expectedUnitPrice]. */
    @Step("Добавляем товар {productId} в корзину")
    fun add(productId: String, quantity: Int, expectedUnitPrice: String) {
        val card = cards.findBy(attribute("data-product-id", productId)).name("Карточка продукта $productId")
        val input = card.find("input[name='quantity']").name("Количество продукта $productId в своей корзине")
        val add = card.find("button[type='submit']").name("Положить продукт $productId в корзину")
        card.shouldBe(visible)
        input.shouldBe(enabled).setValue(quantity.toString()).shouldHave(value(quantity.toString()))
        add.shouldBe(enabled).click()
        cartItems.shouldHave(text("$quantity × $expectedUnitPrice"))
        submit.shouldBe(enabled)
    }

    /** Проверяет, что в карточке товара [productId] покупатель видит категорию [productType]. */
    @Step("Проверяем тип {productType} в карточке товара {productId}")
    fun checkProductType(productId: String, productType: ProductType) {
        val card = cards.findBy(attribute("data-product-id", productId))
        card.find(".product-type").name("Тип товара $productId").shouldBe(visible).shouldHave(exactText(productType.label))
    }

    /** Обновляет каталог, пока у товара [productId] не появятся остаток [quantity] и цена [unitPrice]. */
    @Step("Ждём, пока в каталоге появится товар {productId} в количестве {quantity} шт. по {unitPrice} ₽")
    fun awaitProduct(productId: String, quantity: Int, unitPrice: String) {
        SelenideWait(WebDriverRunner.getWebDriver(), 40000, 500).until {
            val card = cards.findBy(attribute("data-product-id", productId))
            if (card.exists() && card.find(".stock").text == "Доступно: $quantity" && card.find(".price").text == "$unitPrice ₽") {
                true
            } else {
                refresh.shouldBe(enabled.because("обновление каталога должно быть доступно после завершения предыдущего запроса")).click()
                refresh.shouldBe(enabled.because("новый каталог должен загрузиться перед проверкой поставки"))
                false
            }
        }
        val card = cards.findBy(attribute("data-product-id", productId))
        card.shouldBe(visible.because("оприходованный товар должен появиться в каталоге"))
        card.find(".stock").shouldHave(exactText("Доступно: $quantity").because("каталог должен показывать ожидаемый остаток"))
        card.find(".price").shouldHave(exactText("$unitPrice ₽").because("цена должна включать тарифную наценку"))
    }

    /** Возвращает номер позиции [productId] в каталоге, чтобы сверить его с номером в сообщении о покупке. */
    @Step("Смотрим номер позиции товара {productId} в каталоге")
    fun stockItemId(productId: String): String {
        val card = cards.findBy(attribute("data-product-id", productId))
        return card.shouldBe(visible.because("позиция должна быть доступна до чтения её идентификатора"))
            .find("form").getAttribute("data-stock").shouldNotBeNull()
    }

    /** Нажимает «Оформить заявку». Что увидит покупатель после нажатия, проверяет сам сценарий. */
    @Step("Нажимаем «Оформить заявку»")
    fun submit() {
        submit.shouldBe(visible, enabled).click()
    }

    /** Нажимает кнопку обновления каталога и корзины, не перезагружая страницу. */
    @Step("Обновляем каталог и корзину")
    fun refresh() {
        refresh.shouldBe(visible, enabled).click()
    }

    /** Обновляет страницу в той же вкладке, чтобы браузер мог восстановить запрос из sessionStorage. */
    @Step("Обновляем страницу в той же вкладке")
    fun reload() {
        Selenide.refresh()
    }

    /** Ждёт на странице статус PUBLISHED. Он означает, что магазин отправил заявку в Kafka. */
    @Step("Проверяем, что магазин сообщил об отправке заявки в Kafka")
    fun checkPublished() {
        operation.shouldHave(text("PUBLISHED — заявка передана в Kafka."), Duration.ofSeconds(40))
    }

    /** Проверяет, что покупатель видит сообщение «Результат оформления неизвестен» до обновления страницы. */
    @Step("Проверяем, что на странице написано «Результат оформления неизвестен»")
    fun checkUnknownOutcome() {
        operation.shouldHave(text("Результат оформления неизвестен"))
    }

    /** Проверяет, что после повтора браузер показывает номер уже принятой заявки [submissionId]. */
    @Step("Сверяем номер заявки на странице с номером {submissionId}")
    fun checkSubmissionId(submissionId: String) {
        operation.shouldHave(text("Номер: $submissionId"))
    }

    /** Сверяет сумму на странице с ожидаемой суммой покупки [expectedAmount] в рублях. */
    @Step("Проверяем, что сумма в корзине составляет {expectedAmount} ₽")
    fun checkTotal(expectedAmount: String) {
        total.shouldHave(exactText("Итого: $expectedAmount ₽"))
    }

    /** Возвращает номер корзины магазина [storeId] из текущей вкладки для сверки с заявкой. */
    @Step("Узнаём номер открытой на странице корзины")
    fun cartId(storeId: String): String {
        return Selenide.executeJavaScript<String>("const raw=sessionStorage.getItem(arguments[0]); return raw ? JSON.parse(raw).cartId : null", "shop:v1:cart:$storeId").shouldNotBeNull()
    }
}
