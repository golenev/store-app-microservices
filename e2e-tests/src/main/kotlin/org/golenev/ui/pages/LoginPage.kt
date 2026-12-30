package org.golenev.ui.pages

import com.codeborne.selenide.Condition.visible
import com.codeborne.selenide.Selenide
import com.codeborne.selenide.Selenide.`$`
import com.codeborne.selenide.WebDriverRunner
import org.golenev.ui.allure.name
import org.openqa.selenium.By

/** Вход администратора через обычную форму магазина. Пароль не передаётся обработчику шагов Selenide. */
class LoginPage {
    /** Открывает защищённую главную страницу и дожидается формы входа в новом браузере. */
    fun open() {
        Selenide.open("/index.html")
        `$`("#login").name("Форма входа").shouldBe(visible)
    }

    /** Вводит [username] и [password] и ждёт возвращения на главную после успешной проверки пароля. */
    fun signIn(username: String, password: String) {
        `$`("#username").name("Логин администратора").setValue(username)
        WebDriverRunner.getWebDriver().findElement(By.id("password")).sendKeys(password)
        `$`("#sign-in").name("Войти").click()
        `$`("#logout").name("Выход из магазина").shouldBe(visible)
    }
}
