package org.golenev.utils

import org.awaitility.Awaitility.await
import org.awaitility.core.ConditionTimeoutException
import java.time.Duration

/**
 * Выполняет [assertion] в потоке теста с интервалом 2 секунды, пока проверка не пройдёт.
 * Повторяет только при [AssertionError]. На ожидание отводится 120 секунд.
 * При таймауте выбрасывает [AssertionError] с [timeoutMessage] и исходной причиной.
 */
internal fun untilAsserted(timeoutMessage: String, assertion: () -> Unit) {
    try {
        await()
            .pollInSameThread()
            .atMost(Duration.ofSeconds(120))
            .pollInterval(Duration.ofSeconds(2))
            .untilAsserted(assertion)
    } catch (timeout: ConditionTimeoutException) {
        throw AssertionError(timeoutMessage, timeout)
    }
}
