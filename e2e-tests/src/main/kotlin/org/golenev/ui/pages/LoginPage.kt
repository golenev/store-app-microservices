package org.golenev.ui.pages

import com.codeborne.selenide.Selenide.`$`
import org.golenev.ui.allure.name
import org.openqa.selenium.By

/** Вход администратора через обычную форму магазина. Пароль не передаётся обработчику шагов Selenide. */
class LoginPage {
    val form = `$`("#login").name("Форма входа")
    val username = `$`("#username").name("Логин администратора")
    val password = By.id("password")
    val signIn = `$`("#sign-in").name("Войти")
    val logout = `$`("#logout").name("Выход из магазина")
}
