package org.golenev.tests.cart

import com.codeborne.selenide.WebDriverRunner.getSelenideProxy
import com.fasterxml.jackson.module.kotlin.readValue
import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotBeBlank
import io.qameta.allure.AllureId
import io.qameta.allure.Epic
import io.qameta.allure.Feature
import org.golenev.commondto.DeliveryLine
import org.golenev.commondto.PreparedCart
import org.golenev.commondto.ProductType
import org.golenev.commondto.Submission
import org.golenev.commondto.SubmitCart
import org.golenev.db.tables.inventory.InventoryDao
import org.golenev.db.tables.stockExpenses.StockExpensesDao
import org.golenev.restapi.awaitStockIncrease
import org.golenev.restapi.createCartWithItem
import org.golenev.restapi.installStoreCookie
import org.golenev.restapi.openNewCart
import org.golenev.restapi.openPreparedCart
import org.golenev.restapi.publishDelivery
import org.golenev.restapi.requestAdminAccess
import org.golenev.tests.BrowserTest
import org.golenev.tests.catalog.checkCatalogItem
import org.golenev.tests.catalog.checkSoldOut
import org.golenev.tests.catalog.shouldShowStock
import org.golenev.ui.config.interceptRequestBody
import org.golenev.ui.config.interceptSubmissionKeys
import org.golenev.ui.config.replaceResponseBody
import org.golenev.ui.pages.catalogPage
import org.golenev.utils.JsonUtils
import org.golenev.utils.step
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * Проверяем, что увидит покупатель, если изменится цена, закончится товар или не придёт подтверждение
 * покупки. Остатки и списания сверяем с базой магазина.
 * Перед каждой покупкой начинает новую сессию администратора в браузере текущего теста.
 */
@Epic("Учебный магазин")
@Feature("Остатки и оформление корзины")
class HtmlE2ETest : BrowserTest() {
    private val storeId = "S-1"
    private lateinit var accessToken: String

    /**
     * Перед каждой покупкой получает новую cookie через API. Открывает общедоступный файл STORE,
     * чтобы установить cookie на домене магазина до перехода в каталог.
     * Передаёт в запрос входа cookie и токен из ответа CSRF. Проверяет статус каждого ответа
     * до чтения данных, чтобы при отказе STORE была видна причина остановки.
     * Для входа в браузере использует только имя и значение SHOP_ACCESS из ответа STORE.
     * Значение той же cookie передаёт как Bearer в запросах подготовки текущего сценария.
     * Если WebDriver отклонил cookie, проверка сохраняет исходную причину отказа.
     */
    @BeforeEach
    fun prepareSession() {
        step("Входим через API STORE и передаём cookie администратора в браузер") {
            val access = requestAdminAccess()
            installStoreCookie(access)
            accessToken = access.value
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
        val (cable, stockId, cartId) = prepareCartTemplate(quantity = 2)
        val product = cable.productId
        step("Открываем корзину и проверяем, что два кабеля по 120 ₽ стоят 240 ₽") {
            openPreparedCart(storeId, cartId)
            checkCatalogItem(product, stockId, quantity = 5, unitPrice = "120.00")
            catalogPage.cart.item(stockId).shouldShow("Кабель", "2 × 120.00 ₽ = 240.00 ₽")
            catalogPage.cart.shouldHaveTotal("240.00")
        }
        step("Через REST поставляем ещё пять кабелей $product по 200 ₽ и ждём приход в STORE") {
            val restock = cable.copy(quantity = 5, purchasePrice = "200.00", description = "Пополнение")
            publishDelivery(accessToken, storeId, restock)
            awaitStockIncrease(accessToken, storeId, product, previousQuantity = 5)
        }
        step("Проверяем новую цену 240 ₽ для всех десяти кабелей и сумму корзины 480 ₽") {
            catalogPage.open()
            checkCatalogItem(product, stockId, quantity = 10, unitPrice = "240.00")
            catalogPage.cart.item(stockId).shouldShow("Кабель", "2 × 240.00 ₽ = 480.00 ₽")
            catalogPage.cart.shouldHaveTotal("480.00")
        }
        step("Покупаем два кабеля и проверяем, что осталось восемь") {
            catalogPage.cart.submit()
            catalogPage.cart.awaitPublished()
            catalogPage.awaitLoaded()
            catalogPage.card(product).shouldShowStock(quantity = 8, unitPrice = "240.00")
            catalogPage.cart.shouldHaveTotal("480.00")
        }
        step("Через REST поставляем ещё один кабель $product по 300 ₽ и ждём приход в STORE") {
            val restock = cable.copy(quantity = 1, purchasePrice = "300.00", description = "После покупки")
            publishDelivery(accessToken, storeId, restock)
            awaitStockIncrease(accessToken, storeId, product, previousQuantity = 8)
        }
        step("Проверяем, что в каталоге девять кабелей по 360 ₽, а сумма покупки осталась 480 ₽") {
            catalogPage.open()
            checkCatalogItem(product, stockId, quantity = 9, unitPrice = "360.00")
            catalogPage.cart.item(stockId).shouldShow("Кабель", "2 × 240.00 ₽ = 480.00 ₽")
            catalogPage.cart.shouldHaveTotal("480.00")
            val stockUuid = shouldNotThrowAny { UUID.fromString(stockId) }
            val expenses = StockExpensesDao.findByStockItemId(stockUuid)
            expenses.shouldHaveSize(1)
            expenses.single().quantity.shouldBe(2)
        }
    }

    /**
     * E2E. Покупатель забрал последние пять кабелей. Открываем новую корзину в браузере и проверяем, что
     * выбрать количество и нажать «В корзину» нельзя. По одному остатку в базе мы бы этого не узнали.
     * Начинает новую покупку в том же магазине и проверяет, что корзина открыта и пуста.
     */
    @Test
    @AllureId("165")
    @DisplayName("Распроданный товар нельзя добавить в новую корзину")
    fun sellOut() {
        val (cable, stockId, firstCart) = prepareCartTemplate(quantity = 5)
        val product = cable.productId
        step("Открываем корзину со всеми пятью кабелями и проверяем остаток до покупки") {
            openPreparedCart(storeId, firstCart)
            checkCatalogItem(product, stockId, quantity = 5, unitPrice = "120.00")
            catalogPage.cart.item(stockId).shouldShow("Кабель", "5 × 120.00 ₽ = 600.00 ₽")
        }
        step("Покупаем все пять кабелей $product за 600 ₽") {
            catalogPage.cart.shouldHaveTotal("600.00")
            catalogPage.cart.submit()
            catalogPage.cart.awaitPublished()
        }
        step("Проверяем, что и в каталоге, и в базе магазина осталось 0 кабелей") {
            catalogPage.awaitLoaded()
            catalogPage.card(product).shouldShowStock(quantity = 0, unitPrice = "120.00")
            InventoryDao.findByStoreAndProduct(storeId, product).shouldNotBeNull().availableQuantity.shouldBe(0)
        }
        step("Открываем новую корзину и проверяем, что распроданный товар нельзя добавить") {
            val nextCart = openNewCart(storeId)
            checkNewCart(firstCart, nextCart)
            checkSoldOut(product)
            catalogPage.cart.shouldHaveTotal("0.00")
        }
    }

    /**
     * E2E. Имитируем ситуацию, когда магазин уже принял заявку и списал один кабель,
     * но покупатель не увидел подтверждения. Он обновляет страницу. Проверяем, что браузер
     * повторил запрос с тем же ключом и показал номер первой заявки. Из пяти кабелей осталось четыре.
     * Проверяет, что после повтора браузер показывает номер уже принятой заявки [submissionId].
     * Если повторить запрос вручную через API, можно пропустить потерю ключа при перезагрузке.
     */
    @Test
    @AllureId("151")
    @DisplayName("После перезагрузки покупатель видит номер первой заявки, товар списан один раз")
    fun lostResponse() {
        val (cable, stockItemId, cartId) = prepareCartTemplate(quantity = 1)
        val product = cable.productId
        step("Открываем корзину с одним кабелем и проверяем остаток до покупки") {
            openPreparedCart(storeId, cartId)
            checkCatalogItem(product, stockItemId, quantity = 5, unitPrice = "120.00")
            catalogPage.cart.item(stockItemId).shouldShow("Кабель", "1 × 120.00 ₽ = 120.00 ₽")
        }
        val stockId = shouldNotThrowAny { UUID.fromString(stockItemId) }
        val path = "/stores/$storeId/carts/$cartId/submit"
        val proxy = getSelenideProxy()
        val keys = interceptSubmissionKeys(proxy, path) {
            val (originalBody, responseBody) = replaceResponseBody(proxy, path, "{broken") {
                interceptRequestBody(proxy, path) {
                    step("Оформляем покупку одного кабеля за 120 ₽") {
                        catalogPage.cart.shouldHaveTotal("120.00")
                        catalogPage.cart.submit()
                    }
                    step("Проверяем, что покупатель видит сообщение «Результат оформления неизвестен»") {
                        catalogPage.cart.awaitUnknownOutcome()
                    }
                }
            }
            val submissionId = step("Запоминаем номер принятой заявки до повтора оформления") {
                val accepted = JsonUtils.objectMapper.readValue<Submission>(responseBody)
                accepted.cartId.shouldBe(cartId)
                accepted.submissionId
            }
            val expense = step("До перезагрузки проверяем, что магазин уже списал один кабель из пяти") {
                val rows = StockExpensesDao.findByStockItemId(stockId)
                rows.shouldHaveSize(1)
                val row = rows.single()
                row.storeId.shouldBe(storeId)
                row.submissionId.toString().shouldBe(submissionId)
                row.quantity.shouldBe(1)
                InventoryDao.findByStoreAndProduct(storeId, product).shouldNotBeNull().availableQuantity.shouldBe(4)
                row
            }
            val repeatedBody = interceptRequestBody(proxy, path) {
                step("Покупатель не увидел подтверждения и обновляет страницу") { catalogPage.reload() }
                step("Проверяем, что на странице появился номер первой заявки и статус PUBLISHED") {
                    catalogPage.cart.awaitPublished()
                    catalogPage.cart.operationText().shouldContain("Номер: $submissionId")
                }
            }
            step("Сравниваем оба запроса и проверяем, что в магазине осталось четыре кабеля и одно списание") {
                val original = readSubmitRequest(originalBody)
                original.shouldBe(SubmitCart(1))
                readSubmitRequest(repeatedBody).shouldBe(original)
                catalogPage.awaitLoaded()
                catalogPage.card(product).shouldShowStock(quantity = 4, unitPrice = "120.00")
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
     * Через REST поставляет пять новых кабелей по 100 ₽ в [storeId] и ждёт их появления в каталоге STORE.
     * Создаёт отдельную корзину с [quantity] кабелями. Возвращает строку поставки, номер позиции и номер
     * корзины, которую сценарий затем откроет в браузере.
     */
    private fun prepareCartTemplate(quantity: Int): PreparedCart {
        val productId = UUID.randomUUID().toString()
        val cable = DeliveryLine(
            lineId = "L-1",
            productId = productId,
            productType = ProductType.NON_FOOD,
            shortName = "Кабель",
            description = "Первая поставка",
            quantity = 5,
            purchasePrice = "100.00"
        )
        step("Через REST поставляем в магазин $storeId пять кабелей $productId по 100 ₽") {
            publishDelivery(accessToken, storeId, cable)
        }
        val stockItemId = step("Ждём первый приход кабелей в STORE и получаем номер позиции") {
            awaitStockIncrease(accessToken, storeId, productId, previousQuantity = 0)
        }
        val cartId = step("Через REST создаём корзину и добавляем кабель $productId, количество $quantity шт.") {
            createCartWithItem(accessToken, storeId, stockItemId, quantity)
        }
        return PreparedCart(cable, stockItemId, cartId)
    }
}
