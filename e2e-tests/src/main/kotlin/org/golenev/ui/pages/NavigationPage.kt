package org.golenev.ui.pages

import com.codeborne.selenide.CollectionCondition.exactTexts
import com.codeborne.selenide.Condition.enabled
import com.codeborne.selenide.Condition.value
import com.codeborne.selenide.Condition.visible
import com.codeborne.selenide.Selenide
import com.codeborne.selenide.Selenide.`$`
import io.qameta.allure.Step
import org.golenev.ui.allure.name

/** Проверяет навигацию сохранённых страниц, не передавая их элементы сценарию. */
class NavigationPage {
    /** Открывает заданный публичный HTML-путь и проверяет доступность навигации. */
    @Step("Открываем страницу и ожидаем готовность")
    fun open(path: String) {
        Selenide.open(path)
        `$`("nav[aria-label='Навигация']").name("Навигация сохранённой страницы $path").shouldBe(visible)
    }

    /** Проверяет полный список на текущей странице и выбор [storeId] после загрузки настроек. */
    @Step("Проверяем оба магазина и активный магазин {storeId}")
    fun checkStores(storeId: String) {
        val picker = `$`("#store-id").name("Выбор магазина")
        picker.shouldBe(visible, enabled).shouldHave(value(storeId))
        picker.findAll("option").name("Магазины на сайте")
            .shouldHave(exactTexts("S-1 · Москва", "S-2 · Санкт-Петербург"))
    }
}
