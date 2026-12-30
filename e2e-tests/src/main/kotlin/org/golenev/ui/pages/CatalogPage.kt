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

    /** Открывает каталог и ждёт готовность независимой корзины, созданной сервером. */
    @Step("Открываем страницу и ожидаем готовность")
    fun open() {
        Selenide.open("/products.html")
        newCart.shouldBe(visible, enabled)
    }

    /** Открывает новую корзину в том же магазине и ждёт пустой состав и доступность управления. */
    @Step("Начинаем новую покупку в том же магазине")
    fun startNewCart() {
        newCart.shouldBe(visible, enabled).click()
        cartItems.shouldHave(exactText("Корзина пуста."))
        cartState.shouldHave(text("Корзина открыта."))
        newCart.shouldBe(enabled)
    }

    /** Проверяет, что при нулевом остатке нельзя выбрать количество и положить товар [productId] в открытую корзину. */
    @Step("Проверяем недоступность распроданного товара {productId}")
    fun checkSoldOut(productId: String) {
        val card = cards.findBy(attribute("data-product-id", productId))
        card.find(".stock").shouldHave(exactText("Доступно: 0"))
        card.find("input[name='quantity']").shouldBe(visible, disabled)
        card.find("button[type='submit']").shouldBe(visible, disabled)
    }

    /** Задаёт количество через карточку продукта с нужным UUID и проверяет отображённую серверную позицию корзины. */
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

    /** Находит карточку по коду поставленного товара и проверяет подпись типа для покупателя. */
    @Step("Проверяем тип {productType} в карточке товара {productId}")
    fun checkProductType(productId: String, productType: ProductType) {
        val card = cards.findBy(attribute("data-product-id", productId))
        card.find(".product-type").name("Тип товара $productId").shouldBe(visible).shouldHave(exactText(productType.label))
    }

    /** Обновляет каталог до появления ожидаемого остатка и цены; ожидание доставки между сервисами остаётся внутри страницы. */
    @Step("Ожидаем товар {productId}: остаток {quantity}, цена {unitPrice}")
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

    /** Читает идентификатор остатка из формы выбранного товара для независимого сопоставления с сообщением заявки. */
    @Step("Читаем идентификатор позиции каталога {productId}")
    fun stockItemId(productId: String): String {
        val card = cards.findBy(attribute("data-product-id", productId))
        return card.shouldBe(visible.because("позиция должна быть доступна до чтения её идентификатора"))
            .find("form").getAttribute("data-stock").shouldNotBeNull()
    }

    /** Нажимает оформление заявки. Ожидаемый успешный переход или отказ сценарий проверяет отдельно. */
    @Step("Отправляем оформление корзины")
    fun submit() {
        submit.shouldBe(visible, enabled).click()
    }

    /** Обновляет каталог и корзину кнопкой приложения, сохраняя текущий пользовательский процесс. */
    @Step("Обновляем каталог и корзину")
    fun refresh() {
        refresh.shouldBe(visible, enabled).click()
    }

    /** Перезагружает ту же вкладку, сохраняя её идентификаторы в sessionStorage. */
    @Step("Перезагружаем страницу с сохранённой операцией")
    fun reload() {
        Selenide.refresh()
    }

    /** Ждёт отображённое подтверждение передачи заявки в Kafka. Это не подтверждение оплаты. */
    @Step("Проверяем передачу принятой заявки")
    fun checkPublished() {
        operation.shouldHave(text("PUBLISHED — заявка передана в Kafka."), Duration.ofSeconds(40))
    }

    /** Проверяет состояние неизвестного результата оформления перед повтором или перезагрузкой. */
    @Step("Проверяем сообщение о неизвестном результате операции")
    fun checkUnknownOutcome() {
        operation.shouldHave(text("Результат оформления неизвестен"))
    }

    /** Проверяет, что после повтора браузер показывает номер уже принятой заявки [submissionId]. */
    @Step("Проверяем номер принятой заявки {submissionId}")
    fun checkSubmissionId(submissionId: String) {
        operation.shouldHave(text("Номер: $submissionId"))
    }

    /** Проверяет точную серверную сумму корзины. Вычисления денег с плавающей точкой в браузере не используются. */
    @Step("Проверяем сумму корзины {expectedAmount}")
    fun checkTotal(expectedAmount: String) {
        total.shouldHave(exactText("Итого: $expectedAmount ₽"))
    }

    /** Читает сохранённый cartId нужного магазина для сопоставления операции UI с сервером и историей запросов. */
    @Step("Читаем идентификатор текущей корзины")
    fun cartId(storeId: String): String {
        return Selenide.executeJavaScript<String>("const raw=sessionStorage.getItem(arguments[0]); return raw ? JSON.parse(raw).cartId : null", "shop:v1:cart:$storeId").shouldNotBeNull()
    }
}
