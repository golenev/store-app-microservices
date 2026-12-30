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

/**
 * Проверяем, что увидит покупатель, если изменится цена, закончится товар или не придёт подтверждение
 * покупки. Остатки и списания сверяем с базой магазина.
 */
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
     * E2E. Покупатель положил в корзину два кабеля по 120 ₽. После новой поставки он оформляет их уже по 240
     * ₽. Когда цена вырастет до 360 ₽, в оформленной заявке на странице должны остаться 480 ₽. Даже при верном
     * ответе API браузер мог пересчитать покупку по новой цене и показать 720 ₽.
     */
    @Test
    @AllureId("150")
    @DisplayName("Новая поставка меняет сумму в открытой корзине, а цена оформленной покупки остаётся прежней")
    fun priceSnapshot() {
        val product = prepareCartTemplate(quantity = 2)
        val stockId = catalogPage.stockItemId(product)
        step("В корзине два кабеля по 120 ₽ на сумму 240 ₽") { catalogPage.checkTotal("240.00") }
        step("Поставляем ещё пять кабелей $product по 200 ₽") {
            supplierPage.open()
            supplierPage.newDelivery()
            supplierPage.fill(product, 5, "200.00", "Кабель", "Пополнение")
            supplierPage.send()
            supplierPage.checkPosted()
        }
        step("Проверяем новую цену 240 ₽ для всех десяти кабелей и сумму корзины 480 ₽") {
            catalogPage.open()
            catalogPage.awaitProduct(product, 10, "240.00")
            catalogPage.stockItemId(product).shouldBe(stockId)
            catalogPage.checkTotal("480.00")
        }
        step("Покупаем два кабеля и проверяем, что осталось восемь") {
            catalogPage.submit()
            catalogPage.checkPublished()
            catalogPage.awaitProduct(product, 8, "240.00")
            catalogPage.checkTotal("480.00")
        }
        step("Поставляем ещё один кабель $product по 300 ₽") {
            supplierPage.open()
            supplierPage.newDelivery()
            supplierPage.fill(product, 1, "300.00", "Кабель", "После покупки")
            supplierPage.send()
            supplierPage.checkPosted()
        }
        step("Проверяем, что в каталоге девять кабелей по 360 ₽, а сумма покупки осталась 480 ₽") {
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
     * E2E. Покупатель забрал последние пять кабелей. Открываем новую корзину в браузере и проверяем, что
     * выбрать количество и нажать «В корзину» нельзя. По одному остатку в базе мы бы этого не узнали.
     */
    @Test
    @AllureId("165")
    @DisplayName("Распроданный товар нельзя добавить в новую корзину")
    fun sellOut() {
        val product = prepareCartTemplate(quantity = 5)
        val firstCart = catalogPage.cartId(storeId)
        step("Покупаем все пять кабелей $product за 600 ₽") {
            catalogPage.checkTotal("600.00")
            catalogPage.submit()
            catalogPage.checkPublished()
        }
        step("Проверяем, что и в каталоге, и в базе магазина осталось 0 кабелей") {
            catalogPage.awaitProduct(product, 0, "120.00")
            InventoryDao.findByStoreAndProduct(storeId, product).shouldNotBeNull().availableQuantity.shouldBe(0)
        }
        step("Открываем новую корзину и проверяем, что распроданный товар нельзя добавить") {
            catalogPage.startNewCart()
            catalogPage.cartId(storeId).shouldNotBe(firstCart)
            catalogPage.checkSoldOut(product)
            catalogPage.checkTotal("0.00")
        }
    }

    /**
     * E2E. Имитируем ситуацию, когда магазин уже принял заявку и списал один кабель,
     * но покупатель не увидел подтверждения. Он обновляет страницу. Проверяем, что браузер
     * повторил запрос с тем же ключом и показал номер первой заявки. Из пяти кабелей осталось четыре.
     * Если повторить запрос вручную через API, можно пропустить потерю ключа при перезагрузке.
     */
    @Test
    @AllureId("151")
    @DisplayName("После перезагрузки покупатель видит номер первой заявки, товар списан один раз")
    fun lostResponse() {
        val product = prepareCartTemplate(quantity = 1)
        catalogPage.checkTotal("120.00")
        val stockId = UUID.fromString(catalogPage.stockItemId(product))
        val path = "/stores/$storeId/carts/${catalogPage.cartId(storeId)}/submit"
        val proxy = getSelenideProxy()
        val keys = interceptSubmissionKeys(proxy, path) {
            val originalBody = interceptRequestBody(proxy, path) {
                replaceResponseBody(proxy, path, "{broken") {
                    step("Оформляем покупку одного кабеля за 120 ₽") { catalogPage.submit() }
                    step("Проверяем, что покупатель видит сообщение «Результат оформления неизвестен»") { catalogPage.checkUnknownOutcome() }
                }
            }
            val expense = step("До перезагрузки проверяем, что магазин уже списал один кабель из пяти") {
                val rows = StockExpensesDao.findByStockItemId(stockId)
                rows.shouldHaveSize(1)
                val row = rows.single()
                row.storeId.shouldBe(storeId)
                row.quantity.shouldBe(1)
                InventoryDao.findByStoreAndProduct(storeId, product).shouldNotBeNull().availableQuantity.shouldBe(4)
                row
            }
            val repeatedBody = interceptRequestBody(proxy, path) {
                step("Покупатель не увидел подтверждения и обновляет страницу") { catalogPage.reload() }
                step("Проверяем, что на странице появился номер первой заявки и статус PUBLISHED") {
                    catalogPage.checkPublished()
                    catalogPage.checkSubmissionId(expense.submissionId.toString())
                }
            }
            step("Сравниваем оба запроса и проверяем, что в магазине осталось четыре кабеля и одно списание") {
                JsonUtils.objectMapper.readValue<SubmitCart>(originalBody).shouldBe(SubmitCart(1))
                repeatedBody.shouldBe(originalBody)
                catalogPage.awaitProduct(product, 4, "120.00")
                InventoryDao.findByStoreAndProduct(storeId, product).shouldNotBeNull().availableQuantity.shouldBe(4)
                StockExpensesDao.findByStockItemId(stockId).shouldBe(listOf(expense))
            }
        }
        step("Сверяем ключи обоих запросов на оформление") {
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
        step("Поставляем в магазин $storeId пять кабелей $product по 100 ₽") {
            supplierPage.open()
            supplierPage.fill(product, 5, "100.00", "Кабель", "Первая поставка")
            supplierPage.send()
            supplierPage.checkPosted()
        }
        step("Проверяем, что в наличии пять кабелей по 120 ₽, и добавляем в корзину $quantity шт.") {
            catalogPage.open()
            catalogPage.awaitProduct(product, 5, "120.00")
            catalogPage.add(product, quantity, "120.00")
            catalogPage.awaitProduct(product, 5, "120.00")
        }
        return product
    }
}
