package org.golenev.tests.e2e_tests

import com.codeborne.selenide.Selenide
import com.codeborne.selenide.WebDriverRunner.getSelenideProxy
import com.codeborne.selenide.logevents.LogEventListener
import com.codeborne.selenide.logevents.SelenideLogger
import com.fasterxml.jackson.module.kotlin.readValue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldNotBeBlank
import io.qameta.allure.AllureId
import io.qameta.allure.Epic
import io.qameta.allure.Feature
import org.golenev.commondto.SubmitCart
import org.golenev.db.tables.inventory.InventoryDao
import org.golenev.db.tables.stockExpenses.StockExpensesDao
import org.golenev.ui.allure.UiElementNameRegistry
import org.golenev.ui.config.DriverConfig
import org.golenev.ui.config.interceptRequestBody
import org.golenev.ui.config.interceptSubmissionKeys
import org.golenev.ui.config.replaceResponseBody
import org.golenev.ui.pages.catalogPage
import org.golenev.ui.pages.supplierPage
import org.golenev.utils.JsonUtils
import org.golenev.utils.step
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.util.UUID

/** Проверяет переоценку остатка, продажу последней единицы и повтор оформления в браузере с независимым чтением STORE. */
@Epic("Учебный магазин")
@Feature("Остатки и оформление корзины")
class HtmlE2ETest {
    private val storeId = "S-1"

    /** Перед каждым сценарием настраивает Selenide, встроенный прокси и запись действий браузера в отчёт Allure. */
    @BeforeEach
    fun setUp() {
        DriverConfig().setup()
    }

    /** Закрывает браузер и освобождает обработчик и имена элементов в Allure. Данные магазина сохраняются. */
    @AfterEach
    fun tearDown() {
        try {
            Selenide.closeWebDriver()
        } finally {
            SelenideLogger.removeListener<LogEventListener>("ReadableAllureSelenide")
            UiElementNameRegistry.clear()
        }
    }

    /**
     * Новая поставка меняет цену открытой корзины. После оформления ещё одна поставка не должна изменить принятую сумму.
     * E2E. Здесь мы повторяем поставку через браузер. Только так увидим, если страница покажет новую цену и для уже
     * оформленной покупки.
     */
    @Test
    @AllureId("150")
    @DisplayName("Пополнение меняет цену всего остатка и открытой корзины, оформленная сумма сохраняется")
    fun priceSnapshot() {
        val product = prepareCartTemplate(quantity = 2)
        val stockId = catalogPage.stockItemId(product)
        step("Проверяем первоначальную сумму открытой корзины 240 рублей") { catalogPage.checkTotal("240.00") }
        step("Заводим новую поставку пяти единиц того же товара $product по 200 рублей") {
            supplierPage.open()
            supplierPage.newDelivery()
            supplierPage.fill(product, 5, "200.00", "Кабель", "Пополнение")
            supplierPage.send()
            supplierPage.checkPosted()
        }
        step("Проверяем десять единиц на прежней позиции по 240 рублей и сумму корзины 480 рублей") {
            catalogPage.open()
            catalogPage.awaitProduct(product, 10, "240.00")
            catalogPage.stockItemId(product).shouldBe(stockId)
            catalogPage.checkTotal("480.00")
        }
        step("Оформляем покупку двух единиц и проверяем остаток восьми") {
            catalogPage.submit()
            catalogPage.checkPublished()
            catalogPage.awaitProduct(product, 8, "240.00")
            catalogPage.checkTotal("480.00")
        }
        step("Пополняем остаток ещё на одну единицу товара $product по 300 рублей") {
            supplierPage.open()
            supplierPage.newDelivery()
            supplierPage.fill(product, 1, "300.00", "Кабель", "После покупки")
            supplierPage.send()
            supplierPage.checkPosted()
        }
        step("Проверяем девять единиц по 360 рублей и прежнюю сумму принятой заявки 480 рублей") {
            catalogPage.open()
            catalogPage.awaitProduct(product, 9, "360.00")
            catalogPage.stockItemId(product).shouldBe(stockId)
            catalogPage.checkTotal("480.00")
            val expenses = StockExpensesDao.findByStockItemId(UUID.fromString(stockId))
            expenses.shouldHaveSize(1)
            expenses.single().quantity.shouldBe(2)
        }
    }

    /**
     * Выкупаем все пять единиц товара. В STORE остаётся ноль, новая открытая корзина не позволяет купить товар повторно.
     * E2E. Здесь мы открываем новую корзину в браузере, потому что нулевой остаток в БД сам по себе не блокирует
     * кнопку добавления.
     */
    @Test
    @AllureId("165")
    @DisplayName("После выкупа всего остатка товар нельзя добавить в новую корзину")
    fun sellOut() {
        val product = prepareCartTemplate(quantity = 5)
        val firstCart = catalogPage.cartId(storeId)
        step("Оформляем все пять единиц товара $product за 600 рублей") {
            catalogPage.checkTotal("600.00")
            catalogPage.submit()
            catalogPage.checkPublished()
        }
        step("Проверяем нулевой остаток на витрине и в STORE") {
            catalogPage.awaitProduct(product, 0, "120.00")
            InventoryDao.findByStoreAndProduct(storeId, product).shouldNotBeNull().availableQuantity.shouldBe(0)
        }
        step("Начинаем новую покупку и проверяем, что распроданный товар нельзя положить в корзину") {
            catalogPage.startNewCart()
            catalogPage.cartId(storeId).shouldNotBe(firstCart)
            catalogPage.checkSoldOut(product)
            catalogPage.checkTotal("0.00")
        }
    }

    /**
     * Покупаем одну единицу из пяти и подменяем только ответ сервера. После перезагрузки браузер
     * повторяет запрос с прежним ключом и получает номер первой заявки. В STORE остаётся один расход.
     * E2E. Здесь мы портим ответ и перезагружаем страницу, потому что серверный повтор с готовым ключом скрыл бы
     * потерю ключа браузером.
     */
    @Test
    @AllureId("151")
    @DisplayName("Повтор оформления после потери ответа возвращает ту же заявку и не списывает товар второй раз")
    fun lostResponse() {
        val product = prepareCartTemplate(quantity = 1)
        catalogPage.checkTotal("120.00")
        val stockId = UUID.fromString(catalogPage.stockItemId(product))
        val path = "/stores/$storeId/carts/${catalogPage.cartId(storeId)}/submit"
        val proxy = getSelenideProxy()
        val keys = interceptSubmissionKeys(proxy, path) {
            val originalBody = interceptRequestBody(proxy, path) {
                replaceResponseBody(proxy, path, "{broken") {
                    step("Отправляем оформление подготовленной корзины") { catalogPage.submit() }
                    step("Проверяем сообщение о неизвестном результате") { catalogPage.checkUnknownOutcome() }
                }
            }
            val expense = step("До повтора убеждаемся, что первая заявка уже списала одну единицу") {
                val rows = StockExpensesDao.findByStockItemId(stockId)
                rows.shouldHaveSize(1)
                val row = rows.single()
                row.storeId.shouldBe(storeId)
                row.quantity.shouldBe(1)
                InventoryDao.findByStoreAndProduct(storeId, product).shouldNotBeNull().availableQuantity.shouldBe(4)
                row
            }
            val repeatedBody = interceptRequestBody(proxy, path) {
                step("Перезагружаем вкладку с сохранённым оформлением") { catalogPage.reload() }
                step("Проверяем передачу ранее принятой заявки") {
                    catalogPage.checkPublished()
                    catalogPage.checkSubmissionId(expense.submissionId.toString())
                }
            }
            step("Проверяем повтор исходного оформления и единственное списание") {
                JsonUtils.objectMapper.readValue<SubmitCart>(originalBody).shouldBe(SubmitCart(1))
                repeatedBody.shouldBe(originalBody)
                catalogPage.awaitProduct(product, 4, "120.00")
                InventoryDao.findByStoreAndProduct(storeId, product).shouldNotBeNull().availableQuantity.shouldBe(4)
                StockExpensesDao.findByStockItemId(stockId).shouldBe(listOf(expense))
            }
        }
        step("Проверяем сохранение ключа оформления при повторе") {
            keys.shouldHaveSize(2)
            keys.first().shouldNotBeNull().shouldNotBeBlank()
            keys.last().shouldBe(keys.first())
        }
    }

    /**
     * Поставляет пять единиц нового товара по 100 рублей через форму и ждёт цену 120 рублей в каталоге STORE.
     * Добавляет [quantity] единиц в корзину и возвращает UUID товара. Остаток до оформления сохраняется.
     */
    private fun prepareCartTemplate(quantity: Int): String {
        val product = UUID.randomUUID().toString()
        step("Поставляем пять единиц товара $product по 100 рублей в магазин $storeId") {
            supplierPage.open()
            supplierPage.fill(product, 5, "100.00", "Кабель", "Первая поставка")
            supplierPage.send()
            supplierPage.checkPosted()
        }
        step("Проверяем пять единиц по 120 рублей и добавляем в корзину $quantity шт.") {
            catalogPage.open()
            catalogPage.awaitProduct(product, 5, "120.00")
            catalogPage.add(product, quantity, "120.00")
            catalogPage.awaitProduct(product, 5, "120.00")
        }
        return product
    }
}
