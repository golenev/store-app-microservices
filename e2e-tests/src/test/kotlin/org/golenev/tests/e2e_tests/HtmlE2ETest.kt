package org.golenev.tests.e2e_tests

import com.codeborne.selenide.Selenide.open
import com.codeborne.selenide.Selenide.webdriver
import com.codeborne.selenide.WebDriverConditions.url
import com.codeborne.selenide.WebDriverRunner.getSelenideProxy
import com.codeborne.selenide.WebDriverRunner.getWebDriver
import com.fasterxml.jackson.module.kotlin.readValue
import io.kotest.assertions.throwables.shouldNotThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotBeBlank
import io.kotest.matchers.string.shouldStartWith
import io.qameta.allure.AllureId
import io.qameta.allure.Epic
import io.qameta.allure.Feature
import org.golenev.commondto.Submission
import org.golenev.commondto.SubmitCart
import org.golenev.config.Environment
import org.golenev.db.tables.inventory.InventoryDao
import org.golenev.db.tables.stockExpenses.StockExpensesDao
import org.golenev.restapi.endpoints.StoreServiceDao
import org.golenev.tests.BrowserTest
import org.golenev.ui.config.captureNewCartId
import org.golenev.ui.config.interceptRequestBody
import org.golenev.ui.config.interceptSubmissionKeys
import org.golenev.ui.config.replaceResponseBody
import org.golenev.ui.pages.catalogPage
import org.golenev.ui.pages.supplierPage
import org.golenev.utils.JsonUtils
import org.golenev.utils.step
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.openqa.selenium.Cookie
import org.openqa.selenium.WebDriverException
import java.util.UUID

/**
 * Проверяем, что увидит покупатель, если изменится цена, закончится товар или не придёт подтверждение
 * покупки. Остатки и списания сверяем с базой магазина.
 */
@Epic("Учебный магазин")
@Feature("Остатки и оформление корзины")
class HtmlE2ETest : BrowserTest() {
    private val storeId = "S-1"

    /**
     * Перед каждой покупкой получает новую cookie через API. Открывает общедоступный файл STORE,
     * чтобы установить cookie на домене магазина до перехода на защищённую страницу поставщика.
     * Передаёт в запрос входа cookie и токен из ответа CSRF. Проверяет статус каждого ответа
     * до чтения данных, чтобы при отказе STORE была видна причина остановки.
     * Если WebDriver отклонил cookie, проверка сохраняет исходную причину отказа.
     */
    @BeforeEach
    fun loginViaApiTemplate() {
        step("Входим через API STORE и передаём cookie администратора в браузер") {
            val password = Environment.ADMIN_PASSWORD
            val csrfResponse = StoreServiceDao.getCsrf()
            csrfResponse.statusCode.shouldBe(200)
            val csrfCookie = withClue("STORE не вернул cookie XSRF-TOKEN") {
                csrfResponse.cookie("XSRF-TOKEN").shouldNotBeNull()
            }
            val csrfToken = withClue("STORE не вернул токен CSRF") {
                csrfResponse.jsonPath().getString("token").shouldNotBeNull()
            }

            val loginResponse = StoreServiceDao.login(
                username = "admin",
                password = password,
                csrfCookie = csrfCookie,
                csrfToken = csrfToken
            )
            loginResponse.statusCode.shouldBe(204)
            val access = withClue("STORE не вернул cookie SHOP_ACCESS после входа") {
                loginResponse.detailedCookie("SHOP_ACCESS").shouldNotBeNull()
            }
            access.value.shouldNotBeNull().shouldNotBeBlank()

            val publicUrl = "${Environment.STORE_URL.trimEnd('/')}/shop.css"
            open(publicUrl)
            webdriver().shouldHave(url(publicUrl))
            val cookie = Cookie.Builder(access.name, access.value)
                .path(access.path)
                .isHttpOnly(access.isHttpOnly)
                .isSecure(access.isSecured)
                .sameSite(access.sameSite)
                .expiresOn(access.expiryDate)
                .build()
            shouldNotThrow<WebDriverException> {
                getWebDriver().manage().addCookie(cookie)
            }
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
        val (product, stockId) = prepareCartTemplate(quantity = 2)
        step("Проверяем, что два кабеля по 120 ₽ стоят 240 ₽") { catalogPage.cart.shouldHaveTotal("240.00") }
        step("Поставляем ещё пять кабелей $product по 200 ₽") {
            supplierPage.open()
            supplierPage.newDelivery()
            supplierPage.fill(product, 5, "200.00", "Кабель", "Пополнение")
            supplierPage.send()
            supplierPage.awaitPosted()
            supplierPage.canGenerateProductId().shouldBe(false)
        }
        step("Проверяем новую цену 240 ₽ для всех десяти кабелей и сумму корзины 480 ₽") {
            catalogPage.open()
            catalogPage.awaitProduct(product, 10, "240.00").stockItemId().shouldBe(stockId)
            catalogPage.cart.item(stockId).shouldShow("Кабель", "2 × 240.00 ₽ = 480.00 ₽")
            catalogPage.cart.shouldHaveTotal("480.00")
        }
        step("Покупаем два кабеля и проверяем, что осталось восемь") {
            catalogPage.cart.submit()
            catalogPage.cart.awaitPublished()
            catalogPage.awaitProduct(product, 8, "240.00")
            catalogPage.cart.shouldHaveTotal("480.00")
        }
        step("Поставляем ещё один кабель $product по 300 ₽") {
            supplierPage.open()
            supplierPage.newDelivery()
            supplierPage.fill(product, 1, "300.00", "Кабель", "После покупки")
            supplierPage.send()
            supplierPage.awaitPosted()
            supplierPage.canGenerateProductId().shouldBe(false)
        }
        step("Проверяем, что в каталоге девять кабелей по 360 ₽, а сумма покупки осталась 480 ₽") {
            catalogPage.open()
            catalogPage.awaitProduct(product, 9, "360.00").stockItemId().shouldBe(stockId)
            catalogPage.cart.item(stockId).shouldShow("Кабель", "2 × 240.00 ₽ = 480.00 ₽")
            catalogPage.cart.shouldHaveTotal("480.00")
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
        val (product, _, firstCart) = prepareCartTemplate(quantity = 5)
        step("Покупаем все пять кабелей $product за 600 ₽") {
            catalogPage.cart.shouldHaveTotal("600.00")
            catalogPage.cart.submit()
            catalogPage.cart.awaitPublished()
        }
        step("Проверяем, что и в каталоге, и в базе магазина осталось 0 кабелей") {
            catalogPage.awaitProduct(product, 0, "120.00")
            InventoryDao.findByStoreAndProduct(storeId, product).shouldNotBeNull().availableQuantity.shouldBe(0)
        }
        step("Открываем новую корзину и проверяем, что распроданный товар нельзя добавить") {
            checkNewCart(firstCart)
            checkSoldOut(product)
            catalogPage.cart.shouldHaveTotal("0.00")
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
        val (product, stockItemId, cartId) = prepareCartTemplate(quantity = 1)
        val stockId = UUID.fromString(stockItemId)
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
                    checkSubmissionId(submissionId)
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

    /** Начинает новую покупку в том же магазине и проверяет, что корзина открыта и пуста. */
    private fun checkNewCart(firstCart: String) {
        val nextCart = captureNewCartId(storeId) { catalogPage.startNewCart() }
        nextCart.shouldNotBe(firstCart)
        catalogPage.cart.itemsText().shouldBe("Корзина пуста.")
        catalogPage.cart.stateText().shouldContain("Корзина открыта.")
    }

    /** Проверяет, что при нулевом остатке нельзя выбрать количество и положить товар [productId] в открытую корзину. */
    private fun checkSoldOut(productId: String) {
        val card = catalogPage.card(productId)
        card.stockText().shouldBe("Доступно: 0")
        card.canEditQuantity().shouldBe(false)
        card.canAdd().shouldBe(false)
    }

    /** Проверяет, что после повтора браузер показывает номер уже принятой заявки [submissionId]. */
    private fun checkSubmissionId(submissionId: String) {
        catalogPage.cart.operationText().shouldContain("Номер: $submissionId")
    }

    /**
     * Поставляет пять единиц нового товара по 100 рублей через форму и ждёт цену 120 рублей в каталоге STORE.
     * Добавляет [quantity] единиц в корзину и возвращает UUID товара. Остаток до оформления сохраняется.
     * В карточке товара [productId] указывает [quantity] и сверяет цену в корзине с [expectedUnitPrice].
     * Вместе с UUID возвращает номера позиции каталога и новой корзины для проверки покупки.
     */
    private fun prepareCartTemplate(quantity: Int): PreparedCart {
        val productId = UUID.randomUUID().toString()
        val expectedUnitPrice = "120.00"
        step("Поставляем в магазин $storeId пять кабелей $productId по 100 ₽") {
            supplierPage.open()
            supplierPage.fill(productId, 5, "100.00", "Кабель", "Первая поставка")
            supplierPage.send()
            supplierPage.awaitPosted()
            supplierPage.canGenerateProductId().shouldBe(false)
        }
        val cartId = step("Открываем каталог и запоминаем номер новой корзины") {
            captureNewCartId(storeId) { catalogPage.open() }
        }
        val stockItemId = step("Проверяем, что в наличии пять кабелей по 120 ₽") {
            catalogPage.awaitProduct(productId, 5, expectedUnitPrice).stockItemId()
        }
        step("Добавляем в корзину кабель $productId, количество $quantity шт.") {
            catalogPage.card(productId).add(quantity)
        }
        step("Проверяем количество и цену кабелей в корзине и прежний остаток на витрине") {
            val cart = catalogPage.cart
            cart.awaitReadyToSubmit()
            val item = cart.item(stockItemId)
            item.name().shouldBe("Кабель")
            item.details().shouldStartWith("$quantity × $expectedUnitPrice ₽")
            catalogPage.awaitProduct(productId, 5, expectedUnitPrice)
        }
        return PreparedCart(productId, stockItemId, cartId)
    }
}
