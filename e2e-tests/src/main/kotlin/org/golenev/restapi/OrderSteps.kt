package org.golenev.restapi

import com.codeborne.selenide.WebDriverRunner.getSelenideProxy
import com.fasterxml.jackson.module.kotlin.readValue
import org.golenev.commondto.Submission
import org.golenev.ui.config.interceptResponseBody
import org.golenev.ui.pages.catalogPage
import org.golenev.utils.JsonUtils

/**
 * Оформляет корзину [cartId] магазина [storeId] через браузер и возвращает заявку
 * из перехваченного ответа STORE. На момент ответа публикация ещё может ожидать подтверждения.
 */
internal fun submitOrder(storeId: String, cartId: String): Submission {
    val body = interceptResponseBody(getSelenideProxy(), "/stores/$storeId/carts/$cartId/submit") {
        catalogPage.cart.submit()
    }
    return JsonUtils.objectMapper.readValue<Submission>(body)
}
