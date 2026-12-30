package com.shop.contracts;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.stream.StreamSupport;

import static com.shop.contracts.ContractSupport.JSON;
import static com.shop.contracts.ContractSupport.read;
import static com.shop.contracts.ContractSupport.schema;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет явно заданные JSON-примеры и согласованность OpenAPI со схемой; HTTP-запросы не выполняет. */
class HttpContractTest {
    /**
     * Поставщик сообщает о поставке 10 единиц товара по 100 рублей. Проверяем формат сообщения о поставке.
     * Unit (контракт v1). Готовый пример проверяет допустимость структуры. Отправка поставщиком здесь не
     * выполняется.
     */
    @Test
    void acceptsDeliveryReceivedExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "eventId": "b2000000-0000-4000-8000-000000000001",
                  "eventType": "DeliveryReceived",
                  "schemaVersion": 1,
                  "occurredAt": "2026-10-03T10:00:00Z",
                  "storeId": "S-1",
                  "payload": {
                    "deliveryId": "D-1",
                    "items": [
                      {
                        "lineId": "L-1",
                        "productId": "b1000000-0000-4000-8000-000000000001",
                        "productType": "NON_FOOD",
                        "shortName": "Мыло",
                        "description": "Учебный товар",
                        "quantity": 10,
                        "purchasePrice": "100.00",
                        "currency": "RUB"
                      }
                    ]
                  }
                }
                """);
        assertEquals(Set.of(), schema("DeliveryReceived").validate(example));
    }

    /**
     * Склад сообщает об оприходованном товаре с наценкой и продажной ценой. Проверяем формат сообщения для магазина.
     * Unit (контракт v1). Схема видит форму ценовых полей. Правильность наценки требует исполнения расчёта.
     */
    @Test
    void acceptsGoodsPostedExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "eventId": "b2000000-0000-4000-8000-000000000002",
                  "eventType": "GoodsPosted",
                  "schemaVersion": 1,
                  "occurredAt": "2026-10-03T10:00:02Z",
                  "storeId": "S-1",
                  "payload": {
                    "deliveryId": "D-1",
                    "deliverySequence": 1,
                    "receivedAt": "2026-10-03T10:00:01Z",
                    "postedAt": "2026-10-03T10:00:02Z",
                    "items": [
                      {
                        "lineId": "L-1",
                        "productId": "b1000000-0000-4000-8000-000000000001",
                        "productType": "NON_FOOD",
                        "shortName": "Мыло",
                        "description": "Учебный товар",
                        "quantity": 10,
                        "purchasePrice": "100.00",
                        "currency": "RUB",
                        "markupRate": "0.20",
                        "tariffRuleId": "b3000000-0000-4000-8000-000000000001",
                        "tariffVersion": 1,
                        "salePrice": "120.00"
                      }
                    ]
                  }
                }
                """);
        assertEquals(Set.of(), schema("GoodsPosted").validate(example));
    }

    /**
     * Магазин сообщает о принятой заявке на 3 единицы товара с суммой 360 рублей. Проверяем формат сообщения о заявке.
     * Unit (контракт v1). Проверяем представление заявки без создания заказа и чтения Kafka.
     */
    @Test
    void acceptsOrderSubmittedExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "eventId": "b2000000-0000-4000-8000-000000000003",
                  "eventType": "OrderSubmitted",
                  "schemaVersion": 1,
                  "occurredAt": "2026-10-03T10:00:03Z",
                  "storeId": "S-1",
                  "payload": {
                    "submissionId": "b6000000-0000-4000-8000-000000000001",
                    "cartId": "b5000000-0000-4000-8000-000000000001",
                    "acceptedAt": "2026-10-03T10:00:03Z",
                    "items": [
                      {
                        "stockItemId": "b4000000-0000-4000-8000-000000000001",
                        "productId": "b1000000-0000-4000-8000-000000000001",
                        "shortName": "Мыло",
                        "quantity": 3,
                        "unitPrice": "120.00",
                        "lineTotal": "360.00"
                      }
                    ],
                    "totalAmount": "360.00",
                    "currency": "RUB"
                  }
                }
                """);
        assertEquals(Set.of(), schema("OrderSubmitted").validate(example));
    }

    /**
     * Для расчёта наценки передаём тип товара, закупочную цену, валюту и город. Проверяем, что такой запрос соответствует договорённому формату.
     * Unit (контракт v1). Готового набора полей достаточно для проверки формата. Состав реального URL проверяет
     * клиент.
     */
    @Test
    void acceptsQuoteRequestExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "productType": "NON_FOOD",
                  "purchasePrice": "100.00",
                  "currency": "RUB",
                  "cityId": "MOSCOW"
                }
                """);
        assertEquals(Set.of(), schema("QuoteRequest").validate(example));
    }

    /**
     * Ответ на запрос наценки содержит ставку 20%, идентификатор и версию тарифного правила. Проверяем формат этого ответа.
     * Unit (контракт v1). Проверяем допустимость описания ставки без выбора строки из БД.
     */
    @Test
    void acceptsQuoteResponseExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "markupRate": "0.20",
                  "tariffRuleId": "b3000000-0000-4000-8000-000000000001",
                  "tariffVersion": 1
                }
                """);
        assertEquals(Set.of(), schema("QuoteResponse").validate(example));
    }

    /**
     * Для настройки тарифа задаём группу товаров, город, диапазон цен и наценку. Проверяем формат запроса на создание или замену правила.
     * Unit (контракт v1). Схема проверяет поля примера. Решение о допустимости диапазона принимает сервис.
     */
    @Test
    void acceptsTariffRuleRequestExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "productType": "NON_FOOD",
                  "cityId": "MOSCOW",
                  "currency": "RUB",
                  "lowerBound": "0.00",
                  "upperBound": "500.00",
                  "markupRate": "0.20"
                }
                """);
        assertEquals(Set.of(), schema("TariffRuleRequest").validate(example));
    }

    /**
     * Тарифное правило содержит условия наценки, свой идентификатор и версию. Проверяем формат ответа с одним правилом.
     * Unit (контракт v1). Сопоставляем формат одной записи со схемой без чтения тарифной таблицы.
     */
    @Test
    void acceptsTariffRuleExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "tariffRuleId": "b3000000-0000-4000-8000-000000000001",
                  "version": 1,
                  "productType": "NON_FOOD",
                  "cityId": "MOSCOW",
                  "currency": "RUB",
                  "lowerBound": "0.00",
                  "upperBound": "500.00",
                  "markupRate": "0.20"
                }
                """);
        assertEquals(Set.of(), schema("TariffRule").validate(example));
    }

    /**
     * Список тарифов содержит правило наценки для непродовольственных товаров в Москве. Проверяем формат списка правил.
     * Unit (контракт v1). Массив примера выявляет несовместимость формы списка с описанием правила.
     */
    @Test
    void acceptsTariffRulesExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "items": [
                    {
                      "tariffRuleId": "b3000000-0000-4000-8000-000000000001",
                      "version": 1,
                      "productType": "NON_FOOD",
                      "cityId": "MOSCOW",
                      "currency": "RUB",
                      "lowerBound": "0.00",
                      "upperBound": "500.00",
                      "markupRate": "0.20"
                    }
                  ]
                }
                """);
        assertEquals(Set.of(), schema("TariffRulesResponse").validate(example));
    }

    /**
     * Для поставки, ожидающей расчёта цен, указаны товары, число попыток и время следующей попытки. Проверяем формат ответа WAITING_PRICING.
     * Unit (контракт v1). Схеме достаточно состояния и полей ожидания. Запуск очередной попытки здесь не
     * наблюдаем.
     */
    @Test
    void acceptsDeliveryWaitingExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "storeId": "S-1",
                  "deliveryId": "D-1",
                  "deliverySequence": 1,
                  "state": "WAITING_PRICING",
                  "receivedAt": "2026-10-03T10:00:01Z",
                  "attemptCount": 1,
                  "nextAttemptAt": "2026-10-03T10:00:06Z",
                  "lastError": {
                    "code": "DEPENDENCY_UNAVAILABLE",
                    "message": "TARIFFS недоступен"
                  },
                  "items": [
                    {
                      "lineId": "L-1",
                      "productId": "b1000000-0000-4000-8000-000000000001",
                      "productType": "NON_FOOD",
                      "shortName": "Мыло",
                      "description": "Учебный товар",
                      "quantity": 10,
                      "purchasePrice": "100.00",
                      "currency": "RUB"
                    }
                  ]
                }
                """);
        assertEquals(Set.of(), schema("DeliveryResponse").validate(example));
    }

    /**
     * Для оприходованной поставки указаны продажные цены и время завершения. Проверяем формат ответа POSTED.
     * Unit (контракт v1). Проверяем набор полей проведённой поставки без выполнения расчёта.
     */
    @Test
    void acceptsDeliveryPostedExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "storeId": "S-1",
                  "deliveryId": "D-1",
                  "deliverySequence": 1,
                  "state": "POSTED",
                  "receivedAt": "2026-10-03T10:00:01Z",
                  "postedAt": "2026-10-03T10:00:02Z",
                  "attemptCount": 1,
                  "items": [
                    {
                      "lineId": "L-1",
                      "productId": "b1000000-0000-4000-8000-000000000001",
                      "productType": "NON_FOOD",
                      "shortName": "Мыло",
                      "description": "Учебный товар",
                      "quantity": 10,
                      "purchasePrice": "100.00",
                      "currency": "RUB",
                      "markupRate": "0.20",
                      "tariffRuleId": "b3000000-0000-4000-8000-000000000001",
                      "tariffVersion": 1,
                      "salePrice": "120.00"
                    }
                  ]
                }
                """);
        assertEquals(Set.of(), schema("DeliveryResponse").validate(example));
    }

    /**
     * Для отклонённой поставки указаны причина отказа и исходные данные. Проверяем формат ответа REJECTED.
     * Unit (контракт v1). По образцу проверяем представление отказа, без его сохранения в БД.
     */
    @Test
    void acceptsDeliveryRejectedExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "storeId": "S-1",
                  "deliveryId": "D-1",
                  "deliverySequence": 1,
                  "state": "REJECTED",
                  "receivedAt": "2026-10-03T10:00:01Z",
                  "attemptCount": 0,
                  "lastError": {
                    "code": "VALIDATION_ERROR",
                    "message": "Позиции с повторным productId"
                  },
                  "items": [],
                  "rejectedPayload": {
                    "deliveryId": "D-1",
                    "items": [
                      {
                        "lineId": "L-1",
                        "productId": "b1000000-0000-4000-8000-000000000001",
                        "productType": "NON_FOOD",
                        "shortName": "Мыло",
                        "description": "Учебный товар",
                        "quantity": 10,
                        "purchasePrice": "100.00",
                        "currency": "RUB"
                      },
                      {
                        "lineId": "L-2",
                        "productId": "b1000000-0000-4000-8000-000000000001",
                        "productType": "NON_FOOD",
                        "shortName": "Мыло",
                        "description": "Учебный товар",
                        "quantity": 10,
                        "purchasePrice": "100.00",
                        "currency": "RUB"
                      }
                    ]
                  }
                }
                """);
        assertEquals(Set.of(), schema("DeliveryResponse").validate(example));
    }

    /**
     * Подтверждение отправки поставки в Kafka содержит идентификаторы и статус PUBLISHED. Проверяем формат подтверждения, а не доставку сообщения.
     * Unit (контракт v1). Достаточно формы подтверждения. Факт чтения сообщения складом требует другого
     * наблюдения.
     */
    @Test
    void acceptsDeliveryPublishedExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "eventId": "b2000000-0000-4000-8000-000000000001",
                  "storeId": "S-1",
                  "deliveryId": "D-1",
                  "publicationStatus": "PUBLISHED",
                  "publishedAt": "2026-10-03T10:00:00Z"
                }
                """);
        assertEquals(Set.of(), schema("DeliveryPublishResponse").validate(example));
    }

    /**
     * В каталоге магазина товар показан с ценой и доступным остатком. Проверяем формат данных каталога.
     * Unit (контракт v1). По примеру проверяем вид позиции. Фильтрация по магазину происходит при реальном чтении.
     */
    @Test
    void acceptsCatalogExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "storeId": "S-1",
                  "items": [
                    {
                      "stockItemId": "b4000000-0000-4000-8000-000000000001",
                      "productId": "b1000000-0000-4000-8000-000000000001",
                      "productType": "NON_FOOD",
                      "shortName": "Мыло",
                      "description": "Учебный товар",
                      "unitPrice": "120.00",
                      "currency": "RUB",
                      "availableQuantity": 10
                    }
                  ]
                }
                """);
        assertEquals(Set.of(), schema("CatalogResponse").validate(example));
    }

    /**
     * В открытой корзине указаны выбранный товар, количество, цена и общая сумма. Проверяем формат ответа OPEN.
     * Unit (контракт v1). Пример фиксирует структуру открытой корзины. Изменение цены требует двух состояний
     * магазина.
     */
    @Test
    void acceptsCartOpenExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "storeId": "S-1",
                  "cartId": "b5000000-0000-4000-8000-000000000001",
                  "version": 1,
                  "state": "OPEN",
                  "items": [
                    {
                      "stockItemId": "b4000000-0000-4000-8000-000000000001",
                      "productId": "b1000000-0000-4000-8000-000000000001",
                      "shortName": "Мыло",
                      "quantity": 3,
                      "unitPrice": "120.00",
                      "lineTotal": "360.00"
                    }
                  ],
                  "totalAmount": "360.00",
                  "currency": "RUB"
                }
                """);
        assertEquals(Set.of(), schema("CartResponse").validate(example));
    }

    /**
     * Пустая открытая корзина содержит пустой список товаров и нулевую сумму. Проверяем, что такой ответ допустим.
     * Unit (контракт v1). Пустой массив в примере проверяет допустимость отсутствия позиций без создания корзины.
     */
    @Test
    void acceptsCartEmptyExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "storeId": "S-1",
                  "cartId": "b5000000-0000-4000-8000-000000000001",
                  "version": 0,
                  "state": "OPEN",
                  "items": [],
                  "totalAmount": "0.00",
                  "currency": "RUB"
                }
                """);
        assertEquals(Set.of(), schema("CartResponse").validate(example));
    }

    /**
     * Оформленная корзина содержит принятый состав покупки и идентификатор заявки. Проверяем формат ответа SUBMITTED.
     * Unit (контракт v1). Связь полей со статусом видна на образце. Реальная заявка здесь не создаётся.
     */
    @Test
    void acceptsCartSubmittedExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "storeId": "S-1",
                  "cartId": "b5000000-0000-4000-8000-000000000001",
                  "version": 2,
                  "state": "SUBMITTED",
                  "items": [
                    {
                      "stockItemId": "b4000000-0000-4000-8000-000000000001",
                      "productId": "b1000000-0000-4000-8000-000000000001",
                      "shortName": "Мыло",
                      "quantity": 3,
                      "unitPrice": "120.00",
                      "lineTotal": "360.00"
                    }
                  ],
                  "totalAmount": "360.00",
                  "currency": "RUB",
                  "submissionId": "b6000000-0000-4000-8000-000000000001"
                }
                """);
        assertEquals(Set.of(), schema("CartResponse").validate(example));
    }

    /**
     * Для изменения количества товара в корзине передаём итоговое количество и известную версию корзины. Проверяем формат запроса.
     * Unit (контракт v1). Для проверки состава тела достаточно примера. Сравнение версий выполняет STORE.
     */
    @Test
    void acceptsPutCartItemExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "quantity": 3,
                  "expectedCartVersion": 0
                }
                """);
        assertEquals(Set.of(), schema("PutCartItemRequest").validate(example));
    }

    /**
     * Для оформления корзины передаём её известную версию без клиентских цен и суммы. Проверяем формат тела запроса.
     * Unit (контракт v1). Схема проверяет состав тела. Обязательность заголовка описана отдельно в OpenAPI.
     */
    @Test
    void acceptsSubmitRequestExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "expectedCartVersion": 1
                }
                """);
        assertEquals(Set.of(), schema("SubmitRequest").validate(example));
    }

    /**
     * Принятая заявка ещё ожидает отправки в Kafka: статус PENDING, времени публикации нет. Проверяем формат ответа о заявке.
     * Unit (контракт v1). Проверяем форму ещё не опубликованной заявки до обращения к отправителю.
     */
    @Test
    void acceptsSubmissionPendingExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "storeId": "S-1",
                  "submissionId": "b6000000-0000-4000-8000-000000000001",
                  "cartId": "b5000000-0000-4000-8000-000000000001",
                  "eventId": "b2000000-0000-4000-8000-000000000003",
                  "publicationStatus": "PENDING",
                  "acceptedAt": "2026-10-03T10:00:03Z"
                }
                """);
        assertEquals(Set.of(), schema("SubmissionResponse").validate(example));
    }

    /**
     * Для заявки, отправленной в Kafka, указаны статус PUBLISHED и время публикации. Проверяем формат ответа о заявке.
     * Unit (контракт v1). Указанная дата достаточна для проверки формы ответа. Факт отправки через Kafka здесь не
     * виден.
     */
    @Test
    void acceptsSubmissionPublishedExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "storeId": "S-1",
                  "submissionId": "b6000000-0000-4000-8000-000000000001",
                  "cartId": "b5000000-0000-4000-8000-000000000001",
                  "eventId": "b2000000-0000-4000-8000-000000000003",
                  "publicationStatus": "PUBLISHED",
                  "acceptedAt": "2026-10-03T10:00:03Z",
                  "publishedAt": "2026-10-03T10:00:04Z"
                }
                """);
        assertEquals(Set.of(), schema("SubmissionResponse").validate(example));
    }

    /**
     * Ответ об ошибке содержит код, объяснение и сведения о запросе. Проверяем формат сообщения для клиента.
     * Unit (контракт v1). Сравниваем поля со схемой. Выбор конкретного кода ошибки проверяет обработчик.
     */
    @Test
    void acceptsErrorExample() throws Exception {
        JsonNode example = JSON.readTree("""
                {
                  "timestamp": "2026-10-03T10:00:04Z",
                  "status": 409,
                  "code": "INSUFFICIENT_STOCK",
                  "message": "Недостаточно остатка товара",
                  "path": "/stores/S-1/carts/b5000000-0000-4000-8000-000000000001/submit",
                  "details": [
                    {
                      "field": "items[0].quantity",
                      "message": "Доступно 0, запрошено 3"
                    }
                  ]
                }
                """);
        assertEquals(Set.of(), schema("ErrorResponse").validate(example));
    }

    /**
     * При нулевом остатке пример каталога проходит проверку схемы; ноль разрешён в каталоге.
     * Unit (контракт v1). Достаточно заменить одно число. Поведение кнопки при нуле проверяется в браузере.
     */
    @Test
    void allowsZeroStockInCatalog() throws Exception {
        ObjectNode catalog = (ObjectNode) JSON.readTree("""
                {
                  "storeId": "S-1",
                  "items": [
                    {
                      "stockItemId": "b4000000-0000-4000-8000-000000000001",
                      "productId": "b1000000-0000-4000-8000-000000000001",
                      "productType": "NON_FOOD",
                      "shortName": "Мыло",
                      "description": "Учебный товар",
                      "unitPrice": "120.00",
                      "currency": "RUB",
                      "availableQuantity": 10
                    }
                  ]
                }
                """);
        ((ObjectNode) catalog.at("/items/0")).put("availableQuantity", 0);
        assertTrue(schema("CatalogResponse").validate(catalog).isEmpty());
    }

    /**
     * После замены остатка на отрицательный схема отклоняет пример каталога.
     * Unit (контракт v1). Подмена числа проверяет предел схемы, конкурентное списание требует БД.
     */
    @Test
    void rejectsNegativeStockInCatalog() throws Exception {
        ObjectNode catalog = (ObjectNode) JSON.readTree("""
                {
                  "storeId": "S-1",
                  "items": [
                    {
                      "stockItemId": "b4000000-0000-4000-8000-000000000001",
                      "productId": "b1000000-0000-4000-8000-000000000001",
                      "productType": "NON_FOOD",
                      "shortName": "Мыло",
                      "description": "Учебный товар",
                      "unitPrice": "120.00",
                      "currency": "RUB",
                      "availableQuantity": 10
                    }
                  ]
                }
                """);
        ((ObjectNode) catalog.at("/items/0")).put("availableQuantity", -1);
        assertFalse(schema("CatalogResponse").validate(catalog).isEmpty());
    }

    /**
     * После добавления клиентской суммы схема отклоняет запрос submit с запрещённым полем.
     * Unit (контракт v1). Одно лишнее поле выявляет слишком свободную схему до разбора запроса в STORE.
     */
    @Test
    void rejectsClientSuppliedSubmitTotal() throws Exception {
        ObjectNode request = (ObjectNode) JSON.readTree("""
                {
                  "expectedCartVersion": 1
                }
                """);
        request.put("totalAmount", "0.01");
        assertFalse(schema("SubmitRequest").validate(request).isEmpty());
    }

    /**
     * После удаления expectedCartVersion схема отклоняет запрос submit без обязательной версии.
     * Unit (контракт v1). Удаление поля проверяет обязательность версии, совпадение с сохранённой версией здесь
     * неизвестно.
     */
    @Test
    void rejectsSubmitWithoutExpectedVersion() throws Exception {
        ObjectNode request = (ObjectNode) JSON.readTree("""
                {
                  "expectedCartVersion": 1
                }
                """);
        request.remove("expectedCartVersion");
        assertFalse(schema("SubmitRequest").validate(request).isEmpty());
    }

    /**
     * После удаления publishedAt схема отклоняет ответ о заявке в состоянии PUBLISHED.
     * Unit (контракт v1). Убираем дату из готового ответа, изолируя условие схемы для завершённой публикации.
     */
    @Test
    void publishedSubmissionRequiresTimestamp() throws Exception {
        ObjectNode submission = (ObjectNode) JSON.readTree("""
                {
                  "storeId": "S-1",
                  "submissionId": "b6000000-0000-4000-8000-000000000001",
                  "cartId": "b5000000-0000-4000-8000-000000000001",
                  "eventId": "b2000000-0000-4000-8000-000000000003",
                  "publicationStatus": "PUBLISHED",
                  "acceptedAt": "2026-10-03T10:00:03Z",
                  "publishedAt": "2026-10-03T10:00:04Z"
                }
                """);
        submission.remove("publishedAt");
        assertFalse(schema("SubmissionResponse").validate(submission).isEmpty());
    }

    /**
     * После добавления publishedAt схема отклоняет ответ о заявке в состоянии PENDING.
     * Unit (контракт v1). Меняем только наличие даты, проверяя запрет этого поля для ожидания.
     */
    @Test
    void pendingSubmissionCannotClaimPublishedTimestamp() throws Exception {
        ObjectNode submission = (ObjectNode) JSON.readTree("""
                {
                  "storeId": "S-1",
                  "submissionId": "b6000000-0000-4000-8000-000000000001",
                  "cartId": "b5000000-0000-4000-8000-000000000001",
                  "eventId": "b2000000-0000-4000-8000-000000000003",
                  "publicationStatus": "PENDING",
                  "acceptedAt": "2026-10-03T10:00:03Z"
                }
                """);
        submission.put("publishedAt", "2026-10-03T10:00:04Z");
        assertFalse(schema("SubmissionResponse").validate(submission).isEmpty());
    }

    /**
     * После удаления salePrice схема отклоняет ответ о поставке в состоянии POSTED.
     * Unit (контракт v1). Из примера исчезла только цена продажи. Этого достаточно для проверки условия по
     * статусу.
     */
    @Test
    void postedDeliveryRequiresCalculatedPrice() throws Exception {
        ObjectNode delivery = (ObjectNode) JSON.readTree("""
                {
                  "storeId": "S-1",
                  "deliveryId": "D-1",
                  "deliverySequence": 1,
                  "state": "POSTED",
                  "receivedAt": "2026-10-03T10:00:01Z",
                  "postedAt": "2026-10-03T10:00:02Z",
                  "attemptCount": 1,
                  "items": [
                    {
                      "lineId": "L-1",
                      "productId": "b1000000-0000-4000-8000-000000000001",
                      "productType": "NON_FOOD",
                      "shortName": "Мыло",
                      "description": "Учебный товар",
                      "quantity": 10,
                      "purchasePrice": "100.00",
                      "currency": "RUB",
                      "markupRate": "0.20",
                      "tariffRuleId": "b3000000-0000-4000-8000-000000000001",
                      "tariffVersion": 1,
                      "salePrice": "120.00"
                    }
                  ]
                }
                """);
        ((ObjectNode) delivery.at("/items/0")).remove("salePrice");
        assertFalse(schema("DeliveryResponse").validate(delivery).isEmpty());
    }

    /**
     * После удаления submissionId схема отклоняет ответ о закрытой корзине.
     * Unit (контракт v1). Одна правка примера проверяет обязательность ссылки. Существование заявки требует чтения
     * из БД.
     */
    @Test
    void submittedCartRequiresSubmissionIdentifier() throws Exception {
        ObjectNode cart = (ObjectNode) JSON.readTree("""
                {
                  "storeId": "S-1",
                  "cartId": "b5000000-0000-4000-8000-000000000001",
                  "version": 2,
                  "state": "SUBMITTED",
                  "items": [
                    {
                      "stockItemId": "b4000000-0000-4000-8000-000000000001",
                      "productId": "b1000000-0000-4000-8000-000000000001",
                      "shortName": "Мыло",
                      "quantity": 3,
                      "unitPrice": "120.00",
                      "lineTotal": "360.00"
                    }
                  ],
                  "totalAmount": "360.00",
                  "currency": "RUB",
                  "submissionId": "b6000000-0000-4000-8000-000000000001"
                }
                """);
        cart.remove("submissionId");
        assertFalse(schema("CartResponse").validate(cart).isEmpty());
    }

    /**
     * При отрицательном количестве исходных данных ответ REJECTED допустим, но сам payload поставки не проходит схему.
     * Unit (контракт v1). Один пример позволяет сопоставить требования к исходной строке и описанию отказа.
     */
    @Test
    void rejectedDeliveryCanExposeInvalidOriginalQuantity() throws Exception {
        ObjectNode delivery = (ObjectNode) JSON.readTree("""
                {
                  "storeId": "S-1",
                  "deliveryId": "D-1",
                  "deliverySequence": 1,
                  "state": "REJECTED",
                  "receivedAt": "2026-10-03T10:00:01Z",
                  "attemptCount": 0,
                  "lastError": {
                    "code": "VALIDATION_ERROR",
                    "message": "Позиции с повторным productId"
                  },
                  "items": [],
                  "rejectedPayload": {
                    "deliveryId": "D-1",
                    "items": [
                      {
                        "lineId": "L-1",
                        "productId": "b1000000-0000-4000-8000-000000000001",
                        "productType": "NON_FOOD",
                        "shortName": "Мыло",
                        "description": "Учебный товар",
                        "quantity": 10,
                        "purchasePrice": "100.00",
                        "currency": "RUB"
                      },
                      {
                        "lineId": "L-2",
                        "productId": "b1000000-0000-4000-8000-000000000001",
                        "productType": "NON_FOOD",
                        "shortName": "Мыло",
                        "description": "Учебный товар",
                        "quantity": 10,
                        "purchasePrice": "100.00",
                        "currency": "RUB"
                      }
                    ]
                  }
                }
                """);
        ((ObjectNode) delivery.at("/rejectedPayload/items/0")).put("quantity", -1);
        assertTrue(schema("DeliveryResponse").validate(delivery).isEmpty());
        assertFalse(schema("DeliveryPayload").validate(delivery.path("rejectedPayload")).isEmpty());
    }

    /**
     * После удаления rejectedPayload схема отклоняет ответ REJECTED без исходных данных для диагностики.
     * Unit (контракт v1). Удаление одного поля выявляет неполное описание диагностики в схеме.
     */
    @Test
    void rejectedDeliveryRequiresOriginalPayload() throws Exception {
        ObjectNode delivery = (ObjectNode) JSON.readTree("""
                {
                  "storeId": "S-1",
                  "deliveryId": "D-1",
                  "deliverySequence": 1,
                  "state": "REJECTED",
                  "receivedAt": "2026-10-03T10:00:01Z",
                  "attemptCount": 0,
                  "lastError": {
                    "code": "VALIDATION_ERROR",
                    "message": "Позиции с повторным productId"
                  },
                  "items": [],
                  "rejectedPayload": {
                    "deliveryId": "D-1",
                    "items": [
                      {
                        "lineId": "L-1",
                        "productId": "b1000000-0000-4000-8000-000000000001",
                        "productType": "NON_FOOD",
                        "shortName": "Мыло",
                        "description": "Учебный товар",
                        "quantity": 10,
                        "purchasePrice": "100.00",
                        "currency": "RUB"
                      },
                      {
                        "lineId": "L-2",
                        "productId": "b1000000-0000-4000-8000-000000000001",
                        "productType": "NON_FOOD",
                        "shortName": "Мыло",
                        "description": "Учебный товар",
                        "quantity": 10,
                        "purchasePrice": "100.00",
                        "currency": "RUB"
                      }
                    ]
                  }
                }
                """);
        delivery.remove("rejectedPayload");
        assertFalse(schema("DeliveryResponse").validate(delivery).isEmpty());
    }

    /**
     * После удаления всех позиций схема отклоняет ответ о поставке в состоянии WAITING_PRICING.
     * Unit (контракт v1). Пустой список проверяет минимум числа позиций для данного статуса без расчёта цен.
     */
    @Test
    void waitingDeliveryCannotHaveEmptyItems() throws Exception {
        ObjectNode delivery = (ObjectNode) JSON.readTree("""
                {
                  "storeId": "S-1",
                  "deliveryId": "D-1",
                  "deliverySequence": 1,
                  "state": "WAITING_PRICING",
                  "receivedAt": "2026-10-03T10:00:01Z",
                  "attemptCount": 1,
                  "nextAttemptAt": "2026-10-03T10:00:06Z",
                  "lastError": {
                    "code": "DEPENDENCY_UNAVAILABLE",
                    "message": "TARIFFS недоступен"
                  },
                  "items": [
                    {
                      "lineId": "L-1",
                      "productId": "b1000000-0000-4000-8000-000000000001",
                      "productType": "NON_FOOD",
                      "shortName": "Мыло",
                      "description": "Учебный товар",
                      "quantity": 10,
                      "purchasePrice": "100.00",
                      "currency": "RUB"
                    }
                  ]
                }
                """);
        delivery.putArray("items");
        assertFalse(schema("DeliveryResponse").validate(delivery).isEmpty());
    }

    /**
     * Сверяет полный набор типов с JSON Schema и проверяет, что параметр расчёта наценки в OpenAPI
     * ссылается на тот же перечень, что и строки поставки.
     * Unit (контракт v1). Сравнение описаний выявит расхождение перечней до сборки запроса клиентом.
     */
    @Test
    void quoteAndDeliveryShareProductTypes() throws Exception {
        JsonNode definitions = read("schemas/shop-v1.schema.json").path("$defs");
        ProductType[] types = JSON.treeToValue(definitions.at("/ProductType/enum"), ProductType[].class);
        assertEquals(Set.of(ProductType.values()), Set.of(types));
        assertEquals("#/$defs/ProductType", definitions.at("/DeliveryLine/properties/productType/$ref").asText());

        JsonNode parameters = read("openapi.json").at("/paths/~1tariffs~1quote/get/parameters");
        JsonNode type = StreamSupport.stream(parameters.spliterator(), false)
                .filter(parameter -> parameter.path("name").asText().equals("productType"))
                .findFirst().orElseThrow();
        assertEquals("./schemas/shop-v1.schema.json#/$defs/ProductType", type.at("/schema/$ref").asText());
    }

    /**
     * Для сохранённого OpenAPI проверяет версию и существование каждого определения по внешней ссылке.
     * Unit (контракт v1). Для поиска оборванных ссылок достаточно локальных файлов описания API.
     */
    @Test
    void openApiReferencesResolveToCanonicalDefinitions() throws Exception {
        JsonNode api = read("openapi.json");
        assertEquals("3.1.0", api.path("openapi").asText());
        Set<String> references = new HashSet<>();
        collectReferences(api, references);
        assertFalse(references.isEmpty());
        for (String reference : references) {
            String prefix = "./schemas/shop-v1.schema.json#/$defs/";
            assertTrue(reference.startsWith(prefix), reference);
            assertNotNull(schema(reference.substring(prefix.length())));
        }
    }

    /**
     * Разбирает сохранённый OpenAPI с разрешением внешних ссылок; ожидает документ без диагностических сообщений.
     * Unit (контракт v1). Проверяем, может ли парсер собрать документ. Обработчики запросов здесь не запускаются.
     */
    @Test
    void openApiDocumentParsesWithoutDiagnostics() {
        ParseOptions options = new ParseOptions();
        options.setResolve(true);
        String location = java.util.Objects.requireNonNull(
                getClass().getResource("/contracts/openapi.json")).toExternalForm();
        SwaggerParseResult result = new OpenAPIV3Parser().readLocation(location, null, options);

        assertNotNull(result.getOpenAPI());
        assertTrue(result.getMessages() == null || result.getMessages().isEmpty(),
                () -> String.valueOf(result.getMessages()));
    }

    /**
     * В сохранённом OpenAPI проверяет обязательный заголовок Idempotency-Key и успешный ответ 202 вместо 200 для submit.
     * Unit (контракт v1). Проверяем объявленный метод и ответ. Реакцию STORE на запрос показывает отдельный тест.
     */
    @Test
    void submitDocumentsRequiredKeyAndAcceptedResponse() throws Exception {
        JsonNode operation = read("openapi.json").path("paths")
                .path("/stores/{storeId}/carts/{cartId}/submit").path("post");
        JsonNode key = StreamSupport.stream(operation.path("parameters").spliterator(), false)
                .filter(parameter -> parameter.path("name").asText().equals("Idempotency-Key"))
                .findFirst().orElseThrow();
        assertEquals("header", key.path("in").asText());
        assertTrue(key.path("required").asBoolean());
        assertTrue(operation.path("responses").has("202"));
        assertFalse(operation.path("responses").has("200"));
    }

    /** Обходит переданный JSON и добавляет все ссылки $ref в переданный набор; исходный документ не изменяет. */
    private static void collectReferences(JsonNode node, Set<String> references) {
        if (node.isObject() && node.has("$ref")) {
            references.add(node.path("$ref").asText());
        }
        node.forEach(child -> collectReferences(child, references));
    }
}
