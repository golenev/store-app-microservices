package org.golenev.ui.config

import com.codeborne.selenide.WebDriverRunner.getSelenideProxy
import com.codeborne.selenide.proxy.SelenideProxyServer
import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotBeBlank
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.golenev.utils.JsonUtils
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference

/**
 * Собирает значения Idempotency-Key всех POST-запросов к указанному пути во время действия.
 *
 * Прокси должен принадлежать уже открытому браузеру Selenide. [endpoint] — полный путь
 * оформления одной корзины, без адреса сервера. Сравнение по окончанию URL исключает
 * запросы к другим корзинам; запросы с query-параметрами сюда не входят.
 * [run] выполняет исходное оформление и его повторы, включая проверки промежуточного состояния.
 * Запросы проходят без изменений. Отсутствующий заголовок записывается как null,
 * поэтому тест может явно проверить нарушение контракта, а не потерять такой запрос.
 *
 * Фильтр получает события в потоке прокси; список защищён от одновременной записи.
 * После завершения действия возвращается снимок заголовков в порядке наблюдения запросов.
 * Сама функция не ждёт отправки: действие должно дождаться результата через Selenide
 * либо interceptRequestBody. Фильтр снимается также при исключении; исключение действия
 * передаётся вызывающему тесту. Повторный вызов создаёт новый фильтр и новый список.
 */
fun interceptSubmissionKeys(
    proxyServer: SelenideProxyServer,
    endpoint: String,
    run: () -> Unit,
): List<String?> {
    val keys = CopyOnWriteArrayList<String?>()
    val filterName = UUID.randomUUID().toString()
    proxyServer.addRequestFilter(filterName) { request, _, info ->
        if (info.url.endsWith(endpoint) && request.method().name() == "POST") {
            keys += request.headers().get("Idempotency-Key")
        }
        null
    }
    return try {
        run()
        keys.toList()
    } finally {
        proxyServer.removeRequestFilter(filterName)
    }
}

/**
 * Наблюдает первый POST по [endpoint] во время [run] и возвращает его тело.
 * Действие выполняется со своими ограничениями Selenide; после него ожидание ещё не
 * перехваченного тела ограничено 15 секундами. Временный фильтр снимается в finally
 * при успехе, ошибке действия и тайм-ауте, поэтому следующий вызов не наследует наблюдателя.
 */
fun interceptRequestBody(
    proxyServer: SelenideProxyServer,
    endpoint: String,
    run: () -> Unit,
): String = runBlocking {
    val deferredBody = CompletableDeferred<String>()
    val filterName = UUID.randomUUID().toString()
    proxyServer.addRequestFilter(filterName) { _, httpMessageContents, httpMessageInfo ->
        val isEndpointMatch = httpMessageInfo.url.endsWith(endpoint)
        val isPostMethod = httpMessageInfo.originalRequest.method().name().equals("post", ignoreCase = true)
        if (isEndpointMatch && isPostMethod && deferredBody.isActive) {
            deferredBody.complete(httpMessageContents.textContents)
        }
        null // Не изменяем запрос.
    }
    try {
        run()
        withTimeout(15_000) { deferredBody.await() }
    } finally {
        proxyServer.removeRequestFilter(filterName)
    }
}

/**
 * Наблюдает первый ответ по [endpoint] во время [run] и возвращает его тело.
 * Сопоставляет полный путь POST, чтобы не принять чтение корзины за её создание.
 * Лимит 15 секунд относится только к ожиданию тела после действия, а не к его UI-проверкам.
 * Временный фильтр снимается в finally при любом исходе, включая ошибку действия и тайм-аут.
 */
fun interceptResponseBody(
    proxyServer: SelenideProxyServer,
    endpoint: String,
    run: () -> Unit,
): String = runBlocking {
    val deferredBody = CompletableDeferred<String>()
    val filterName = UUID.randomUUID().toString()
    proxyServer.addResponseFilter(filterName) { _, httpMessageContents, httpMessageInfo ->
        val isEndpointMatch = httpMessageInfo.url.endsWith(endpoint)
        if (isEndpointMatch && httpMessageInfo.originalRequest.method().name() == "POST" && deferredBody.isActive) {
            deferredBody.complete(httpMessageContents.textContents)
        }
    }
    try {
        run()
        withTimeout(15_000) { deferredBody.await() }
    } finally {
        proxyServer.removeResponseFilter(filterName)
    }
}

/**
 * Возвращает номер корзины магазина [storeId] из текущей вкладки для сверки с заявкой.
 * Действие [create] должно создать новую корзину через браузер. Номер берём из ответа на POST.
 * Если страница просто восстановит прежнюю корзину, ожидание завершится по тайм-ауту.
 */
fun captureNewCartId(storeId: String, create: () -> Unit): String {
    val body = interceptResponseBody(getSelenideProxy(), "/stores/$storeId/carts", create)
    return withClue("Ответ магазина $storeId должен содержать номер новой корзины") {
        val cart = shouldNotThrowAny { JsonUtils.objectMapper.readTree(body) }
        val id = cart.get("cartId").shouldNotBeNull()
        id.isTextual.shouldBe(true)
        val cartId = id.textValue()
        cartId.shouldNotBeBlank()
        cartId
    }
}

/**
 * Подменяет тело ответов по endpoint во время действия; временный фильтр снимается также при исключении.
 * Возвращает результат [run] и исходное тело первого ответа на POST до подмены на [responseBody].
 * Действие должно дождаться реакции браузера на подмену. Если ответа не было, вызов завершится ошибкой.
 */
fun <T> replaceResponseBody(
    proxyServer: SelenideProxyServer,
    endpoint: String,
    responseBody: String,
    run: () -> T,
): Pair<T, String> {
    val original = AtomicReference<String>()
    val filterName = UUID.randomUUID().toString()
    proxyServer.addResponseFilter(filterName) { _, contents, info ->
        if (info.url.endsWith(endpoint) && info.originalRequest.method().name() == "POST") {
            original.compareAndSet(null, contents.textContents)
            contents.textContents = responseBody
        }
    }
    return try {
        val result = run()
        result to checkNotNull(original.get()) { "Браузер не получил ответ на POST $endpoint" }
    } finally {
        proxyServer.removeResponseFilter(filterName)
    }
}
