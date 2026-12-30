package org.golenev.tests

import com.codeborne.selenide.Selenide
import com.codeborne.selenide.logevents.LogEventListener
import com.codeborne.selenide.logevents.SelenideLogger
import org.golenev.ui.allure.UiElementNameRegistry
import org.golenev.ui.config.DriverConfig
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach

/** Общая настройка браузерных тестов. Первое открытие страницы запускает Chrome для текущего сценария. */
abstract class BrowserTest {
    /** Перед каждым сценарием настраивает Selenide, встроенный прокси и запись действий браузера в отчёт Allure. */
    @BeforeEach
    fun prepareBrowser() {
        DriverConfig().setup()
    }

    /** Закрывает браузер и освобождает обработчик и имена элементов в Allure. Данные магазина сохраняются. */
    @AfterEach
    fun tearDown() {
        try {
            closeBrowser()
        } finally {
            SelenideLogger.removeListener<LogEventListener>("ReadableAllureSelenide")
            UiElementNameRegistry.clear()
        }
    }

    /** Завершает сеанс текущего теста. Потомок может здесь же освободить свои ресурсы до отключения Allure. */
    protected open fun closeBrowser() {
        Selenide.closeWebDriver()
    }
}
