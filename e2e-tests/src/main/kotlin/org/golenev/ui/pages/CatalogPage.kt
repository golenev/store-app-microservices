package org.golenev.ui.pages

import com.codeborne.selenide.Condition.enabled
import com.codeborne.selenide.Condition.visible
import com.codeborne.selenide.Selenide
import com.codeborne.selenide.Selenide.`$`
import org.golenev.ui.allure.name
import org.golenev.ui.components.Cart
import org.golenev.ui.components.ProductCard

/** Страница каталога и корзины хранит приватные CSS-локаторы. Сценарий вызывает действия и проверки, не получая DOM-элементы. */
class CatalogPage {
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
        val root = `$`("[data-product-id='$productId']").name("Карточка продукта $productId")
        return ProductCard(root, productId)
    }

    /** Ждёт, пока страница завершит загрузку каталога и корзины и разблокирует кнопку обновления. */
    fun awaitLoaded() {
        refresh.shouldBe(visible, enabled.because("страница должна завершить загрузку каталога и корзины"))
    }

    /** Нажимает кнопку обновления каталога и корзины, не перезагружая страницу. */
    fun refresh() {
        refresh.shouldBe(visible, enabled.because("обновление каталога должно быть доступно после завершения предыдущего запроса")).click()
        awaitLoaded()
    }

    /** Обновляет страницу в той же вкладке, чтобы браузер мог восстановить запрос из sessionStorage. */
    fun reload() {
        Selenide.refresh()
    }
}
