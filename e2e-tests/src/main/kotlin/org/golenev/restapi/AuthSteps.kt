package org.golenev.restapi

import com.codeborne.selenide.Selenide.open
import com.codeborne.selenide.Selenide.webdriver
import com.codeborne.selenide.WebDriverConditions.url
import com.codeborne.selenide.WebDriverRunner.getWebDriver
import io.kotest.assertions.throwables.shouldNotThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotBeBlank
import io.restassured.http.Cookie as ApiCookie
import org.golenev.config.Environment
import org.golenev.restapi.endpoints.StoreServiceDao
import org.golenev.utils.step
import org.openqa.selenium.Cookie
import org.openqa.selenium.WebDriverException

/**
 * Перед каждой покупкой получает новую cookie через API. Открывает общедоступный файл STORE,
 * чтобы установить cookie на домене магазина до перехода на защищённую страницу поставщика.
 * Передаёт в запрос входа cookie и токен из ответа CSRF. Проверяет статус каждого ответа
 * до чтения данных, чтобы при отказе STORE была видна причина остановки.
 * Для входа в браузере использует только имя и значение SHOP_ACCESS из ответа STORE.
 * Если WebDriver отклонил cookie, проверка сохраняет исходную причину отказа.
 */
internal fun loginViaApiTemplate() {
    step("Входим через API STORE и передаём cookie администратора в браузер") {
        val access = requestAdminAccess()
        installStoreCookie(access)
    }
}

/**
 * Получает новую сессию администратора STORE. Проверяет ответы до чтения CSRF и SHOP_ACCESS.
 * При ошибке первого запроса не отправляет пароль, при отказе во входе не открывает браузер.
 */
private fun requestAdminAccess(): ApiCookie {
    val password = Environment.ADMIN_PASSWORD
    val csrfResponse = StoreServiceDao.getCsrf()
    csrfResponse.statusCode.shouldBe(200)
    val csrfCookie = withClue("STORE не вернул cookie XSRF-TOKEN") {
        csrfResponse.cookie("XSRF-TOKEN").shouldNotBeNull()
    }
    val csrfToken = withClue("STORE не вернул токен CSRF") {
        csrfResponse.jsonPath().getString("token").shouldNotBeNull()
    }

    val loginResponse = StoreServiceDao.login(
        username = "admin",
        password = password,
        csrfCookie = csrfCookie,
        csrfToken = csrfToken
    )
    loginResponse.statusCode.shouldBe(204)
    val access = withClue("STORE не вернул cookie SHOP_ACCESS после входа") {
        loginResponse.detailedCookie("SHOP_ACCESS").shouldNotBeNull()
    }
    access.value.shouldNotBeNull().shouldNotBeBlank()
    return access
}

/** Открывает домен STORE и передаёт браузеру имя и значение [access]. При отказе сохраняет ошибку WebDriver. */
private fun installStoreCookie(access: ApiCookie) {
    val publicUrl = "${Environment.STORE_URL.trimEnd('/')}/shop.css"
    open(publicUrl)
    webdriver().shouldHave(url(publicUrl))
    val cookie = Cookie(access.name, access.value)
    shouldNotThrow<WebDriverException> {
        getWebDriver().manage().addCookie(cookie)
    }
}
