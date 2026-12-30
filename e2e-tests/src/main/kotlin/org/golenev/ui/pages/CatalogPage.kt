package org.golenev.ui.pages

import com.codeborne.selenide.Condition.attribute
import com.codeborne.selenide.Condition.enabled
import com.codeborne.selenide.Condition.visible
import com.codeborne.selenide.Selenide
import com.codeborne.selenide.Selenide.`$`
import com.codeborne.selenide.SelenideWait
import com.codeborne.selenide.WebDriverRunner
import org.golenev.ui.allure.name
import org.golenev.ui.components.Cart
import org.golenev.ui.components.ProductCard

/** Страница каталога и корзины хранит приватные CSS-локаторы. Сценарий вызывает действия и проверки, не получая DOM-элементы. */
class CatalogPage {
    private val cards = Selenide.`$$`("[data-product-id]").name("Карточки товаров каталога")
    private val newCart = `$`("#new-cart").name("Начать новую корзину")
    private val refresh = `$`("#refresh").name("Обновить каталог и корзину")
    val cart = Cart(`$`("#cart").name("Корзина покупателя"))

    /** Открывает каталог и ждёт, пока покупатель сможет создать корзину. */
    fun open() {
        Selenide.open("/products.html")
        newCart.shouldBe(visible, enabled)
    }

    /** Нажимает кнопку в панели каталога и ждёт, пока страница загрузит новую корзину. */
    fun startNewCart() {
        newCart.shouldBe(visible, enabled).click()
        newCart.shouldBe(enabled)
    }

    /** Возвращает карточку с кодом [productId]. Позиция в списке и совпадения названий не влияют на выбор. */
    fun card(productId: String): ProductCard {
        val root = cards.findBy(attribute("data-product-id", productId)).name("Карточка продукта $productId")
        return ProductCard(root, productId)
    }

    /** Обновляет каталог, пока у товара [productId] не появятся остаток [quantity] и цена [unitPrice]. */
    fun awaitProduct(productId: String, quantity: Int, unitPrice: String): ProductCard {
        val card = card(productId)
        SelenideWait(WebDriverRunner.getWebDriver(), 40_000, 500)
            .withMessage("В каталоге ждём товар $productId в количестве $quantity шт. по $unitPrice ₽")
            .until {
                if (card.shows(quantity, unitPrice)) {
                    true
                } else {
                    refresh()
                    false
                }
            }
        return card
    }

    /** Нажимает кнопку обновления каталога и корзины, не перезагружая страницу. */
    fun refresh() {
        refresh.shouldBe(visible, enabled.because("обновление каталога должно быть доступно после завершения предыдущего запроса")).click()
        refresh.shouldBe(enabled.because("новый каталог должен загрузиться перед проверкой поставки"))
    }

    /** Обновляет страницу в той же вкладке, чтобы браузер мог восстановить запрос из sessionStorage. */
    fun reload() {
        Selenide.refresh()
    }
}
