package org.golenev.tests.order

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.golenev.commondto.CartLine
import org.golenev.commondto.OrderSubmitted
import org.golenev.commondto.Submission
import org.golenev.utils.JsonUtils
import org.golenev.utils.kafka.consumer.ConsumedMessage
import java.time.Instant
import java.util.UUID

/** Сверяет магазин, корзину, сумму и данные события в Kafka с ответом на запрос оформления и условиями покупки. */
internal fun checkEnvelope(
    record: ConsumedMessage<OrderSubmitted>,
    submission: Submission,
    storeId: String,
    cartId: String,
    topic: String,
    total: String
) {
    val event = record.value
    withClue("Топик Kafka для оформленных заявок") { record.topic.shouldBe(topic) }
    withClue("Ключ сообщения Kafka должен совпадать с кодом магазина") { record.key.shouldBe(storeId) }
    withClue("Магазин в ответе на запрос оформления") { submission.storeId.shouldBe(storeId) }
    withClue("Номер корзины в ответе на запрос оформления") { submission.cartId.shouldBe(cartId) }
    withClue("Идентификатор события в Kafka должен совпадать с тем, который вернул магазин") { event.eventId.shouldBe(submission.eventId) }
    withClue("Тип события") { event.eventType.shouldBe("OrderSubmitted") }
    withClue("Версия схемы") { event.schemaVersion.shouldBe(1) }
    withClue("Код магазина в сообщении Kafka") { event.storeId.shouldBe(storeId) }
    withClue("Время события должно совпадать со временем принятия заявки") { event.occurredAt.shouldBe(submission.acceptedAt) }
    withClue("Идентификатор заявки") { event.payload.submissionId.shouldBe(submission.submissionId) }
    withClue("Номер корзины в заявке") { event.payload.cartId.shouldBe(cartId) }
    withClue("Время принятия заявки") { event.payload.acceptedAt.shouldBe(submission.acceptedAt) }
    withClue("Общая сумма заявки") { event.payload.totalAmount.shouldBe(total) }
    withClue("Валюта заявки") { event.payload.currency.shouldBe("RUB") }
    withClue("Для номеров события, заявки и корзины нужны UUID в полном формате") {
        UUID.fromString(event.eventId).toString().shouldBe(event.eventId)
        UUID.fromString(event.payload.submissionId).toString().shouldBe(event.payload.submissionId)
        UUID.fromString(event.payload.cartId).toString().shouldBe(event.payload.cartId)
    }
    withClue("Время принятия заявки должно быть записано в формате ISO 8601 в UTC") {
        event.occurredAt.endsWith("Z").shouldBe(true)
        Instant.parse(event.occurredAt).shouldBe(Instant.parse(event.payload.acceptedAt))
    }
    val json = JsonUtils.objectMapper.readTree(record.rawValue)
    withClue("Сверяем поля сообщения со схемой события") {
        json.fieldNames().asSequence().toSet().shouldBe(setOf("eventId", "eventType", "schemaVersion", "occurredAt", "storeId", "payload"))
        json.get("schemaVersion").isIntegralNumber.shouldBe(true)
    }
    withClue("Сверяем поля заявки со схемой") {
        json.get("payload").fieldNames().asSequence().toSet().shouldBe(setOf("submissionId", "cartId", "acceptedAt", "items", "totalAmount", "currency"))
        json.get("payload").get("totalAmount").isTextual.shouldBe(true)
    }
    json.get("payload").get("items").forEach { line ->
        withClue("Сверяем поля каждой позиции со схемой") {
            line.fieldNames().asSequence().toSet().shouldBe(setOf("stockItemId", "productId", "shortName", "quantity", "unitPrice", "lineTotal"))
            line.get("quantity").isIntegralNumber.shouldBe(true)
            line.get("unitPrice").isTextual.shouldBe(true)
            line.get("lineTotal").isTextual.shouldBe(true)
        }
    }
}

/** Сверяет код, название, количество, цену и сумму по товару в сообщении о покупке. */
internal fun checkLine(actual: CartLine, expected: CartLine) {
    withClue("Идентификатор позиции каталога для товара ${expected.productId}") { actual.stockItemId.shouldBe(expected.stockItemId) }
    withClue("Код товара ${expected.productId} в заявке") { actual.productId.shouldBe(expected.productId) }
    withClue("Название товара ${expected.productId} из каталога") { actual.shortName.shouldBe(expected.shortName) }
    withClue("Количество товара ${expected.productId} в заказе") { actual.quantity.shouldBe(expected.quantity) }
    withClue("Цена товара ${expected.productId} с наценкой") { actual.unitPrice.shouldBe(expected.unitPrice) }
    withClue("Сумма за все единицы товара ${expected.productId}") { actual.lineTotal.shouldBe(expected.lineTotal) }
}
