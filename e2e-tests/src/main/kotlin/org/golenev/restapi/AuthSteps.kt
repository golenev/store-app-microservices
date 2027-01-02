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
import org.openqa.selenium.Cookie
import org.openqa.selenium.WebDriverException

/**
 * Получает новую сессию администратора STORE. Проверяет ответы до чтения CSRF и SHOP_ACCESS.
 * При ошибке первого запроса не отправляет пароль, при отказе во входе не открывает браузер.
 */
internal fun requestAdminAccess(): ApiCookie {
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
internal fun installStoreCookie(access: ApiCookie) {
    val publicUrl = "${Environment.STORE_URL.trimEnd('/')}/shop.css"
    open(publicUrl)
    webdriver().shouldHave(url(publicUrl))
    val cookie = Cookie(access.name, access.value)
    shouldNotThrow<WebDriverException> {
        getWebDriver().manage().addCookie(cookie)
    }
}
