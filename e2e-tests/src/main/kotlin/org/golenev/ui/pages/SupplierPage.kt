package org.golenev.ui.pages

import com.codeborne.selenide.Condition.*
import com.codeborne.selenide.Selenide
import com.codeborne.selenide.Selenide.`$`
import com.codeborne.selenide.SelenideWait
import com.codeborne.selenide.WebDriverRunner
import io.qameta.allure.Step
import org.golenev.commondto.ProductType
import org.golenev.ui.allure.name
import java.time.Duration

/** Страница поставщика хранит локаторы формы и результата приёмки. Действия пользователя выполняются явно. */
class SupplierPage {
    private val form = `$`("#delivery-form").name("Форма новой поставки")
    private val product = form.find("[name='productId']").name("Код продукта поставки")
    private val generate = form.find("#generate-product-id").name("Сгенерировать UUID")
    private val type = form.find("[name='type']").name("Тип товара")
    private val productName = form.find("[name='shortName']").name("Название товара поставки")
    private val description = form.find("[name='description']").name("Описание товара поставки")
    private val quantity = form.find("[name='quantity']").name("Количество поставки")
    private val price = form.find("[name='purchasePrice']").name("Закупочная цена поставки")
    private val submit = form.find("button[type='submit']").name("Отправить поставку")
    private val fresh = `$`("#new-delivery").name("Начать следующую поставку")
    private val result = `$`("#delivery-result").name("Результат приёмки поставки")

    /** Открывает форму и ждёт, пока поставщик сможет отправить текущую поставку или начать новую. */
    @Step("Открываем форму поставщика")
    fun open() {
        Selenide.open("/send-to-kafka.html")
        form.shouldBe(visible)
        SelenideWait(WebDriverRunner.getWebDriver(), 30000, 100).until {
            submit.isEnabled || fresh.isEnabled
        }
    }

    /** Нажимает «Новая поставка» и ждёт, пока можно будет отправить следующую поставку. */
    @Step("Начинаем новую поставку")
    fun newDelivery() {
        fresh.shouldBe(visible, enabled).click()
        submit.shouldBe(enabled)
    }

    /** Заполняет форму для товара NON_FOOD с кодом [productId], количеством [count] и ценой [purchasePrice]. */
    @Step("Указываем товар {productId}, количество {count} шт. и закупочную цену {purchasePrice} ₽")
    fun fill(productId: String, count: Int, purchasePrice: String, shortName: String, details: String) {
        product.shouldBe(enabled).setValue(productId).shouldHave(value(productId))
        fillDetails(ProductType.NON_FOOD, count, purchasePrice, shortName, details)
    }

    /** Выбирает тип по коду API и заполняет данные позиции, сохраняя введённый или сгенерированный UUID. */
    @Step("Выбираем тип {productType}, вводим название, описание, количество и закупочную цену")
    private fun fillDetails(productType: ProductType, count: Int, purchasePrice: String, shortName: String, details: String) {
        type.shouldBe(enabled).selectOptionByValue(productType.name)
        type.shouldHave(value(productType.name))
        productName.setValue(shortName).shouldHave(value(shortName))
        description.setValue(details).shouldHave(value(details))
        quantity.setValue(count.toString()).shouldHave(value(count.toString()))
        price.setValue(purchasePrice).shouldHave(value(purchasePrice))
    }

    /** Отправляет заполненную форму. Результат расчёта цены проверяем отдельным шагом. */
    @Step("Отправляем поставку")
    fun send() {
        submit.shouldBe(visible, enabled).click()
    }

    /** Ждёт, пока склад рассчитает цену и вернёт статус POSTED. Появление товара в магазине проверяем в каталоге. */
    @Step("Проверяем, что склад рассчитал цену и присвоил поставке статус POSTED")
    fun checkPosted() {
        result.shouldHave(text("POSTED — цена рассчитана"), Duration.ofSeconds(40))
        generate.shouldBe(disabled)
    }
}
