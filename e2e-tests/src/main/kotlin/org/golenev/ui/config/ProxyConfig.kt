package org.golenev.ui.config

import com.codeborne.selenide.proxy.SelenideProxyServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.*
import java.util.concurrent.CopyOnWriteArrayList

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
        val isEndpointMatch = httpMessageInfo.url.contains(endpoint)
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
        val isEndpointMatch = httpMessageInfo.url.contains(endpoint)
        if (isEndpointMatch && deferredBody.isActive) {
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

/** Подменяет тело ответов по endpoint во время действия; временный фильтр снимается также при исключении. */
fun replaceResponseBody(
    proxyServer: SelenideProxyServer,
    endpoint: String,
    responseBody: String,
    run: () -> Unit,
) {
    val filterName = UUID.randomUUID().toString()
    proxyServer.addResponseFilter(filterName) { _, httpMessageContents, httpMessageInfo ->
        val isEndpointMatch = httpMessageInfo.url.contains(endpoint)
        if (isEndpointMatch) {
            httpMessageContents.textContents = responseBody
        }
    }
    try { run() } finally { proxyServer.removeResponseFilter(filterName) }
}
