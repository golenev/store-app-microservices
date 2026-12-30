package org.golenev.ui.config

import com.codeborne.selenide.Configuration
import com.codeborne.selenide.logevents.LogEventListener
import com.codeborne.selenide.logevents.SelenideLogger
import org.golenev.ui.allure.ReadableAllureSelenideListener
import org.golenev.ui.allure.UiElementNameRegistry
import org.openqa.selenium.chrome.ChromeOptions
import java.io.File

/**
 * Настраивает Selenide для проверки магазина в Chrome без графического окна.
 * Задаёт адрес магазина, параметры браузера и каталог снимков экрана, включает встроенный прокси
 * и подключает [ReadableAllureSelenideListener] для записи действий на странице в отчёт Allure.
 */
class DriverConfig {
    /** Настраивает текущий последовательный UI-сценарий и устанавливает читаемый обработчик Allure. */
    fun setup() {
        Configuration.browser = "chrome"
        Configuration.browserSize = "1280x900"
        Configuration.timeout = 30_000
        Configuration.fastSetValue = true
        Configuration.pageLoadStrategy = "normal"
        Configuration.headless = true
        Configuration.screenshots = true
        Configuration.proxyEnabled = true
        Configuration.baseUrl = org.golenev.config.Environment.STORE_URL
        Configuration.reportsFolder = File(System.getenv("E2E_ALLURE_RESULTS") ?: "build/allure-results")
            .parentFile.resolve("browser-evidence").absolutePath
        UiElementNameRegistry.clear()
        SelenideLogger.removeListener<LogEventListener>("AllureSelenide")
        SelenideLogger.removeListener<LogEventListener>("ReadableAllureSelenide")
        SelenideLogger.addListener("ReadableAllureSelenide", ReadableAllureSelenideListener())
        Configuration.browserCapabilities = getChromeOptions()
    }

    /** Формирует параметры собственного Chrome; бинарник и драйвер при необходимости передаются окружением запуска. */
    private fun getChromeOptions(): ChromeOptions {
        val options = ChromeOptions().addArguments("--headless=new", "--window-size=1280,900", "--no-sandbox",
            "--disable-dev-shm-usage", "--disable-notifications", "--proxy-bypass-list=<-loopback>")
        System.getenv("E2E_CHROME_BINARY")?.let { options.setBinary(it) }
        System.getenv("E2E_CHROME_DRIVER")?.let { System.setProperty("webdriver.chrome.driver", it) }
        return options
    }
}
