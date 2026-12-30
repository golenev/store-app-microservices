package org.golenev.utils

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe

/** Сравнивает значение с [expected] через Kotest. При несовпадении добавляет [message] к описанию ошибки. */
fun <T> T.shouldBe(
    expected: T,
    message: String,
) {
    withClue(message) {
        this shouldBe expected
    }
}
