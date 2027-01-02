package org.golenev.tests.order

import com.codeborne.selenide.Condition.visible
import com.codeborne.selenide.Selenide.open
import com.codeborne.selenide.Selenide.webdriver
import com.codeborne.selenide.WebDriverConditions.url
import com.codeborne.selenide.WebDriverConditions.urlStartingWith
import com.codeborne.selenide.WebDriverRunner.getWebDriver
import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.qameta.allure.AllureId
import io.qameta.allure.Epic
import io.qameta.allure.Feature
import org.golenev.commondto.CartLine
import org.golenev.commondto.OrderSubmitted
import org.golenev.commondto.ProductType
import org.golenev.config.Environment
import org.golenev.db.tables.inventory.InventoryDao
import org.golenev.db.tables.inventory.InventoryRow
import org.golenev.restapi.submitOrder
import org.golenev.tests.BrowserTest
import org.golenev.tests.cart.shouldHaveTotal
import org.golenev.tests.cart.shouldShow
import org.golenev.tests.catalog.shouldShowStock
import org.golenev.tests.catalog.shouldShowType
import org.golenev.ui.config.captureNewCartId
import org.golenev.ui.pages.LoginPage
import org.golenev.ui.pages.catalogPage
import org.golenev.ui.pages.supplierPage
import org.golenev.utils.kafka.consumer.ConsumerKafkaConfig
import org.golenev.utils.kafka.consumer.runService
import org.golenev.utils.step
import org.golenev.utils.untilAsserted
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * Оформляем покупку в браузере и находим её в Kafka по номеру заявки. Сверяем цены и товары в сообщении с
 * тем, что выбрал покупатель, а остатки в каталоге с записями в базе магазина.
 */
@Epic("Учебный магазин")
@Feature("Поставка и заявка через браузер до сообщения получателю")
@DisplayName("От входа в магазин до сообщения о покупке в Kafka")
class UiOrderKafkaE2ETest : BrowserTest() {
    private val storeId = "S-1"
    private val topic = "store.order-submitted"

    /** Начинает читать Kafka до первой поставки. Каждый тест слушает сообщения независимо от остальных. */
    private val consumer = runService<OrderSubmitted>(
        cfg = ConsumerKafkaConfig(
            bootstrapServers = Environment.KAFKA_BOOTSTRAP,
            awaitTopic = topic
        )
    ) {
        it.payload.submissionId
    }

    /** Закрывает браузер и соединение с Kafka даже при ошибке. Поставки и покупки остаются в магазине. */
    override fun closeBrowser() {
        consumer.use {
            super.closeBrowser()
        }
    }

    /**
     * Без входа магазин перенаправляет на форму. После ввода пароля открывается главная страница.
     * В том же браузере администратор отправляет поставки и оформляет покупку без повторного входа.
     *
     * E2E. Покупатель берёт два кабеля по 120 ₽ и адаптер за 625 ₽. Читаем из Kafka сообщение об этой покупке
     * и сверяем обе позиции и сумму 865 ₽. По сумме в базе магазина не заметим, если в Kafka ушли только
     * кабели.
     *
     * В обеих карточках проверяем категорию NON_FOOD. До оформления в каталоге и базе магазина должны
     * оставаться все 10 кабелей и 4 адаптера. По конечным остаткам 8 и 3 нельзя определить, списал ли
     * магазин товар при оформлении или раньше, когда покупатель добавил его в корзину.
     */
    @Test
    @AllureId("162")
    @DisplayName("В заявке на 865 ₽ два кабеля по 120 ₽ и один адаптер за 625 ₽")
    fun shouldPublishEveryLineOfUiOrderWithDifferentTariffs() {
        val storeUrl = Environment.STORE_URL.trimEnd('/')
        val loginPage = LoginPage()
        step("Открываем главную без входа и проверяем переход на форму авторизации") {
            open("$storeUrl/index.html")
            webdriver().shouldHave(urlStartingWith("$storeUrl/login.html?"))
            loginPage.form.shouldBe(visible)
        }
        step("Вводим логин admin и пароль, нажимаем «Войти»") {
            loginPage.username.setValue("admin")
            getWebDriver().findElement(loginPage.password).sendKeys(Environment.ADMIN_PASSWORD)
            loginPage.signIn.click()
        }
        step("Проверяем возврат на главную страницу и появление кнопки «Выйти»") {
            webdriver().shouldHave(url("$storeUrl/index.html"))
            loginPage.logout.shouldBe(visible)
        }
        consumer.start()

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
        val cable = catalogPage.card(firstProductId)
        val adapter = catalogPage.card(secondProductId)
        step("Ждём обе поставки на витрине") {
            if (cable.isVisible() && adapter.isVisible()) return@step
            untilAsserted("В каталоге ждём кабель $firstProductId и адаптер $secondProductId") {
                catalogPage.refresh()
                withClue("Карточка кабеля") { cable.isVisible().shouldBe(true) }
                withClue("Карточка адаптера") { adapter.isVisible().shouldBe(true) }
            }
        }
        val firstStockId = step("Проверяем категорию кабеля и наличие 10 кабелей по 120 ₽") {
            cable.shouldShowStock(quantity = 10, unitPrice = "120.00")
            cable.shouldShowType(ProductType.NON_FOOD)
            cable.stockItemId()
        }
        val secondStockId = step("Проверяем категорию адаптера и наличие четырёх адаптеров по 625 ₽") {
            adapter.shouldShowStock(quantity = 4, unitPrice = "625.00")
            adapter.shouldShowType(ProductType.NON_FOOD)
            adapter.stockItemId()
        }
        step("Кладём в корзину два кабеля и проверяем сумму 240 ₽") {
            cable.add(2)
            catalogPage.cart.awaitReadyToSubmit()
            catalogPage.cart.shouldHaveTotal("240.00")
        }
        step("Добавляем в ту же корзину один адаптер") {
            adapter.add(1)
            catalogPage.cart.awaitReadyToSubmit()
        }
        step("Проверяем обе строки корзины и общую стоимость покупки 865 ₽") {
            val cart = catalogPage.cart
            cart.item(firstStockId).shouldShow(firstName, "2 × 120.00 ₽ = 240.00 ₽")
            cart.item(secondStockId).shouldShow(secondName, "1 × 625.00 ₽ = 625.00 ₽")
            cart.shouldHaveTotal("865.00")
        }
        step("Проверяем, что до оформления на витрине по-прежнему 10 кабелей и 4 адаптера") {
            cable.shouldShowStock(quantity = 10, unitPrice = "120.00")
            adapter.shouldShowStock(quantity = 4, unitPrice = "625.00")
        }
        val firstStockUuid = shouldNotThrowAny { UUID.fromString(firstStockId) }
        val secondStockUuid = shouldNotThrowAny { UUID.fromString(secondStockId) }
        step("Проверяем, что до оформления в базе магазина осталось 10 кабелей и 4 адаптера") {
            InventoryDao.findByStoreAndProduct(storeId, firstProductId)
                .shouldBe(InventoryRow(firstStockUuid, storeId, firstProductId, 10))
            InventoryDao.findByStoreAndProduct(storeId, secondProductId)
                .shouldBe(InventoryRow(secondStockUuid, storeId, secondProductId, 4))
        }
        val submission = step("Оформляем покупку кабелей и адаптера") {
            submitOrder(storeId, cartId)
        }
        step("Проверяем подтверждение публикации на странице") {
            catalogPage.cart.awaitPublished()
        }
        val record = step("Находим в Kafka сообщение о заявке ${submission.submissionId} на оба товара") {
            val messages = consumer.waitForKeyList(submission.submissionId, max = 1)
            withClue("В топике $topic должно быть сообщение о заявке ${submission.submissionId}") { messages.shouldHaveSize(1) }
            messages.single()
        }
        step("Сверяем сумму и обе позиции заявки в любом порядке") {
            checkEnvelope(record, submission, storeId, cartId, topic, total = "865.00")
            val items = record.value.payload.items
            withClue("В заявке должно быть две строки") { items.shouldHaveSize(2) }
            withClue("В заявке должны быть и кабель, и адаптер, каждый в своей строке") {
                items.map { it.productId }.toSet().shouldBe(setOf(firstProductId, secondProductId))
            }
            checkLine(items.single { it.productId == firstProductId }, CartLine(firstStockId, firstProductId, firstName, 2, "120.00", "240.00"))
            checkLine(items.single { it.productId == secondProductId }, CartLine(secondStockId, secondProductId, secondName, 1, "625.00", "625.00"))
        }
        step("Проверяем, что осталось восемь кабелей и три адаптера") {
            catalogPage.awaitLoaded()
            cable.shouldShowStock(quantity = 8, unitPrice = "120.00")
            adapter.shouldShowStock(quantity = 3, unitPrice = "625.00")
            InventoryDao.findByStoreAndProduct(storeId, firstProductId)
                .shouldBe(InventoryRow(firstStockUuid, storeId, firstProductId, 8))
            InventoryDao.findByStoreAndProduct(storeId, secondProductId)
                .shouldBe(InventoryRow(secondStockUuid, storeId, secondProductId, 3))
            catalogPage.cart.shouldHaveTotal("865.00")
        }
    }
}
