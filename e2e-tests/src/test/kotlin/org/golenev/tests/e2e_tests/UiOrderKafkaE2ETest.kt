package org.golenev.tests.e2e_tests

import com.codeborne.selenide.WebDriverRunner.getSelenideProxy
import com.fasterxml.jackson.module.kotlin.readValue
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.qameta.allure.AllureId
import io.qameta.allure.Epic
import io.qameta.allure.Feature
import org.golenev.commondto.CartLine
import org.golenev.commondto.OrderSubmitted
import org.golenev.commondto.ProductType
import org.golenev.commondto.Submission
import org.golenev.config.Environment
import org.golenev.db.tables.inventory.InventoryDao
import org.golenev.db.tables.inventory.InventoryRow
import org.golenev.tests.BrowserTest
import org.golenev.ui.config.captureNewCartId
import org.golenev.ui.config.interceptResponseBody
import org.golenev.ui.pages.catalogPage
import org.golenev.ui.pages.supplierPage
import org.golenev.utils.JsonUtils
import org.golenev.utils.kafka.consumer.ConsumedMessage
import org.golenev.utils.kafka.consumer.ConsumerKafkaConfig
import org.golenev.utils.kafka.consumer.runService
import org.golenev.utils.step
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

/**
 * Оформляем покупку в браузере и находим её в Kafka по номеру заявки. Сверяем цены и товары в сообщении с
 * тем, что выбрал покупатель, а остатки в каталоге с записями в базе магазина.
 */
@Epic("Учебный магазин")
@Feature("Поставка и заявка через браузер до сообщения получателю")
@DisplayName("От поставки товара до сообщения о покупке в Kafka")
class UiOrderKafkaE2ETest : BrowserTest() {
    private val storeId = "S-1"
    private val topic = "store.order-submitted"
    private val consumer = runService<OrderSubmitted>(ConsumerKafkaConfig(Environment.KAFKA_BOOTSTRAP, topic)) {
        it.payload.submissionId
    }

    /** Начинает читать Kafka до первой поставки. Каждый тест слушает сообщения независимо от остальных. */
    @BeforeEach
    fun startConsumer() {
        consumer.start()
    }

    /** Закрывает браузер и соединение с Kafka даже при ошибке. Поставки и покупки остаются в магазине. */
    override fun closeBrowser() {
        try {
            super.closeBrowser()
        } finally {
            consumer.close()
        }
    }

    /**
     * E2E. Покупатель кладёт в корзину три кабеля по 120 ₽. До оформления в продаже десять кабелей, после
     * покупки семь. По номеру заявки ищем в Kafka сообщение на 360 ₽. Запись в очереди магазина сохранится и в
     * том случае, если отправителю не удалось передать сообщение в Kafka.
     */
    @Test
    @AllureId("161")
    @DisplayName("Из десяти кабелей купили три. В магазине осталось семь, в Kafka пришла заявка на 360 ₽")
    fun shouldPublishCompleteOrderAfterUiDeliveryAndCheckout() {
        val productId = UUID.randomUUID().toString()
        val shortName = "Кабель USB-C «учебный»"
        step("Отправляем поставку из десяти кабелей $productId по 100 ₽") {
            supplierPage.open()
            supplierPage.fill(productId, 10, "100.00", shortName, "Поставка для проверки заявки получателю")
            supplierPage.send()
        }
        step("Проверяем, что цена кабеля рассчитана и кнопка «Сгенерировать UUID» недоступна") {
            supplierPage.awaitPosted()
            supplierPage.canGenerateProductId().shouldBe(false)
        }
        val cartId = step("Открываем каталог и запоминаем номер новой корзины") {
            captureNewCartId(storeId) { catalogPage.open() }
        }
        val stockItemId = step("Проверяем, что в каталоге 10 кабелей $productId по 120 ₽") {
            val card = catalogPage.awaitProduct(productId, 10, "120.00")
            checkProductType(productId, ProductType.NON_FOOD)
            card.stockItemId()
        }
        step("Добавляем в корзину три кабеля $productId") {
            catalogPage.card(productId).add(3)
        }
        step("Проверяем, что три кабеля стоят 360 ₽, а в каталоге и базе магазина по-прежнему 10 кабелей") {
            catalogPage.cart.awaitReadyToSubmit()
            catalogPage.cart.item(stockItemId).shouldShow(shortName, "3 × 120.00 ₽ = 360.00 ₽")
            catalogPage.cart.shouldHaveTotal("360.00")
            catalogPage.awaitProduct(productId, 10, "120.00")
            InventoryDao.findByStoreAndProduct(storeId, productId)
                .shouldBe(InventoryRow(UUID.fromString(stockItemId), storeId, productId, 10))
        }
        val submission = step("Оформляем покупку трёх кабелей $productId") {
            val body = interceptResponseBody(getSelenideProxy(), "/stores/$storeId/carts/$cartId/submit") {
                catalogPage.cart.submit()
                catalogPage.cart.awaitPublished()
            }
            JsonUtils.objectMapper.readValue<Submission>(body)
        }
        val record = step("Находим в Kafka сообщение о заявке ${submission.submissionId}") {
            val messages = consumer.waitForKeyList(submission.submissionId, max = 1)
            withClue("В топике $topic должно быть сообщение о заявке ${submission.submissionId}") { messages.shouldHaveSize(1) }
            messages.single()
        }
        step("Сверяем номер заявки ${submission.submissionId}, состав покупки и сумму в сообщении") {
            checkEnvelope(record, submission, cartId, "360.00")
            withClue("В заявке должна быть одна строка с тремя кабелями") { record.value.payload.items.shouldHaveSize(1) }
            checkLine(record.value.payload.items.single(), CartLine(stockItemId, productId, shortName, 3, "120.00", "360.00"))
        }
        step("Проверяем, что после покупки осталось семь кабелей $productId") {
            catalogPage.refresh()
            catalogPage.awaitProduct(productId, 7, "120.00")
            InventoryDao.findByStoreAndProduct(storeId, productId)
                .shouldBe(InventoryRow(UUID.fromString(stockItemId), storeId, productId, 7))
            catalogPage.cart.shouldHaveTotal("360.00")
        }
    }

    /**
     * E2E. Покупатель берёт два кабеля по 120 ₽ и адаптер за 625 ₽. Читаем из Kafka сообщение об этой покупке
     * и сверяем обе позиции и сумму 865 ₽. По сумме в базе магазина не заметим, если в Kafka ушли только
     * кабели.
     */
    @Test
    @AllureId("162")
    @DisplayName("В заявке на 865 ₽ два кабеля по 120 ₽ и один адаптер за 625 ₽")
    fun shouldPublishEveryLineOfUiOrderWithDifferentTariffs() {
        val firstProductId = UUID.randomUUID().toString()
        val secondProductId = UUID.randomUUID().toString()
        val firstName = "Кабель — тариф 20%"
        val secondName = "Адаптер — тариф 25%"
        step("Отправляем поставку из десяти кабелей $firstProductId по 100 ₽") {
            supplierPage.open()
            supplierPage.fill(firstProductId, 10, "100.00", firstName, "Первый товар заявки")
            supplierPage.send()
        }
        step("Проверяем, что цена кабеля рассчитана и кнопка «Сгенерировать UUID» недоступна") {
            supplierPage.awaitPosted()
            supplierPage.canGenerateProductId().shouldBe(false)
        }
        step("Отправляем вторую поставку из четырёх адаптеров $secondProductId по 500 ₽") {
            supplierPage.newDelivery()
            supplierPage.fill(secondProductId, 4, "500.00", secondName, "Второй товар заявки")
            supplierPage.send()
        }
        step("Проверяем, что цена адаптера рассчитана и кнопка «Сгенерировать UUID» недоступна") {
            supplierPage.awaitPosted()
            supplierPage.canGenerateProductId().shouldBe(false)
        }
        val cartId = step("Открываем каталог и запоминаем номер новой корзины") {
            captureNewCartId(storeId) { catalogPage.open() }
        }
        val firstStockId = step("Проверяем, что в каталоге 10 кабелей по 120 ₽") {
            catalogPage.awaitProduct(firstProductId, 10, "120.00").stockItemId()
        }
        val secondStockId = step("Проверяем, что в каталоге четыре адаптера по 625 ₽") {
            catalogPage.awaitProduct(secondProductId, 4, "625.00").stockItemId()
        }
        step("Кладём в одну корзину два кабеля и один адаптер") {
            catalogPage.card(firstProductId).add(2)
            catalogPage.cart.awaitReadyToSubmit()
            catalogPage.card(secondProductId).add(1)
            catalogPage.cart.awaitReadyToSubmit()
        }
        step("Проверяем обе строки корзины и общую стоимость покупки 865 ₽") {
            val cart = catalogPage.cart
            cart.item(firstStockId).shouldShow(firstName, "2 × 120.00 ₽ = 240.00 ₽")
            cart.item(secondStockId).shouldShow(secondName, "1 × 625.00 ₽ = 625.00 ₽")
            cart.shouldHaveTotal("865.00")
        }
        val submission = step("Оформляем покупку кабелей и адаптера") {
            val body = interceptResponseBody(getSelenideProxy(), "/stores/$storeId/carts/$cartId/submit") {
                catalogPage.cart.submit()
                catalogPage.cart.awaitPublished()
            }
            JsonUtils.objectMapper.readValue<Submission>(body)
        }
        val record = step("Находим в Kafka сообщение о заявке ${submission.submissionId} на оба товара") {
            val messages = consumer.waitForKeyList(submission.submissionId, max = 1)
            withClue("В топике $topic должно быть сообщение о заявке ${submission.submissionId}") { messages.shouldHaveSize(1) }
            messages.single()
        }
        step("Сверяем сумму и обе позиции заявки в любом порядке") {
            checkEnvelope(record, submission, cartId, "865.00")
            val items = record.value.payload.items
            withClue("В заявке должно быть две строки") { items.shouldHaveSize(2) }
            withClue("В заявке должны быть и кабель, и адаптер, каждый в своей строке") {
                items.map { it.productId }.toSet().shouldBe(setOf(firstProductId, secondProductId))
            }
            checkLine(items.single { it.productId == firstProductId }, CartLine(firstStockId, firstProductId, firstName, 2, "120.00", "240.00"))
            checkLine(items.single { it.productId == secondProductId }, CartLine(secondStockId, secondProductId, secondName, 1, "625.00", "625.00"))
        }
        step("Проверяем, что осталось восемь кабелей и три адаптера") {
            catalogPage.refresh()
            catalogPage.awaitProduct(firstProductId, 8, "120.00")
            catalogPage.awaitProduct(secondProductId, 3, "625.00")
            InventoryDao.findByStoreAndProduct(storeId, firstProductId)
                .shouldBe(InventoryRow(UUID.fromString(firstStockId), storeId, firstProductId, 8))
            InventoryDao.findByStoreAndProduct(storeId, secondProductId)
                .shouldBe(InventoryRow(UUID.fromString(secondStockId), storeId, secondProductId, 3))
            catalogPage.cart.shouldHaveTotal("865.00")
        }
    }

    /** Проверяет, что в карточке товара [productId] покупатель видит категорию [productType]. */
    private fun checkProductType(productId: String, productType: ProductType) {
        catalogPage.card(productId).typeLabel().shouldBe(productType.label)
    }

    /** Сверяет магазин, корзину, сумму и данные события в Kafka с ответом на запрос оформления и условиями покупки. */
    private fun checkEnvelope(record: ConsumedMessage<OrderSubmitted>, submission: Submission, cartId: String, total: String) {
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
    private fun checkLine(actual: CartLine, expected: CartLine) {
        withClue("Идентификатор позиции каталога для товара ${expected.productId}") { actual.stockItemId.shouldBe(expected.stockItemId) }
        withClue("Код товара ${expected.productId} в заявке") { actual.productId.shouldBe(expected.productId) }
        withClue("Название товара ${expected.productId} из каталога") { actual.shortName.shouldBe(expected.shortName) }
        withClue("Количество товара ${expected.productId} в заказе") { actual.quantity.shouldBe(expected.quantity) }
        withClue("Цена товара ${expected.productId} с наценкой") { actual.unitPrice.shouldBe(expected.unitPrice) }
        withClue("Сумма за все единицы товара ${expected.productId}") { actual.lineTotal.shouldBe(expected.lineTotal) }
    }
}
