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

/**
 * Сверяем примеры запросов, ответов и событий со схемами. Отдельно проверяем ссылки на схемы в OpenAPI.
 * Запросы к запущенным сервисам не отправляем.
 */
class HttpContractTest {
    /**
     * Unit (контракт v1). Поставщик отправляет десять единиц товара по 100 ₽. Проверяем пример DeliveryReceived
     * по схеме, чтобы сверить формат данных поставщика с тем, который ожидает склад. Доставка сообщения
     * проверяется отдельно.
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
     * Unit (контракт v1). Склад рассчитал наценку 20% и передал товар по 120 ₽. Сверяем пример GoodsPosted со
     * схемой. Она описывает, как передать ставку и цену. Сам расчёт выполняет клиент склада.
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
     * Unit (контракт v1). Покупатель взял три единицы товара на 360 ₽. Проверяем, как в примере OrderSubmitted
     * записаны товары и сумма. Дошла ли конкретная заявка до Kafka, проверяет сквозной тест.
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
     * Unit (контракт v1). Для запроса наценки на товар за 100 ₽ нужны категория, валюта и город. По схеме
     * сверяем состав запроса. Какие параметры склад действительно отправил, видно на HTTP-сервере.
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
     * Unit (контракт v1). Сервис возвращает ставку 20% вместе с номером правила и версией 1. Проверяем формат
     * ответа по схеме. Выбор ставки для конкретного города проверяем на данных в PostgreSQL.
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
     * Unit (контракт v1). Для цен от 0 до 500 ₽ задаём наценку 20%. Проверяем, что описание API допускает такой
     * запрос на создание или замену правила. Запись новых условий в базу проверяем отдельно.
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
     * Unit (контракт v1). Клиент запросил одно правило. В примере ответа есть его UUID, версия и условия
     * наценки. Проверяем их по схеме, чтобы понять, в каком виде клиент получит данные для следующего
     * изменения.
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
     * Unit (контракт v1). В списке тарифов одно правило для Москвы. Сверяем со схемой весь ответ, включая
     * список. Даже единственное правило клиент должен получить внутри списка.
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
     * Unit (контракт v1). Сервис тарифов недоступен. Склад отложил расчёт цены на пять секунд.
     * Проверяем, что схема принимает пример ответа WAITING_PRICING с причиной сбоя и временем следующей
     * попытки. Запустится ли расчёт через пять секунд, по этому примеру узнать нельзя.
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
     * Unit (контракт v1). Склад провёл поставку. В примере POSTED сверяем со схемой время проведения и строки с
     * ценами продажи. Появление товара в каталоге магазина проверяем отдельно.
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
     * Unit (контракт v1). Склад отказал в приёмке. Сверяем пример REJECTED со схемой, чтобы убедиться, что в
     * ответ можно включить причину отказа и исходные данные поставщика.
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
     * Unit (контракт v1). Поставщик получил PUBLISHED и номера события и поставки. Проверяем формат
     * подтверждения отправки. Правильный пример ответа ещё не означает, что склад уже принял товар.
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
     * Unit (контракт v1). В каталоге десять единиц по 120 ₽. Сверяем поля карточки товара со схемой ответа.
     * Чтобы проверить фактический остаток, понадобится сравнить каталог с данными магазина.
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
     * Unit (контракт v1). В открытой корзине три единицы по 120 ₽. Проверяем, как записаны количество, цена и
     * сумма 360 ₽ в ответе OPEN. Пересчёт суммы при изменении цены проверяем на самой корзине.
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
     * Unit (контракт v1). Покупатель только открыл корзину. Если схема требует хотя бы одну позицию, клиент
     * сочтёт новую пустую корзину ошибкой. Проверяем, что для OPEN допустимы пустой список и сумма 0.00.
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
     * Unit (контракт v1). Покупатель оформил корзину на 360 ₽. Проверяем, что ответ SUBMITTED с составом
     * покупки и номером заявки соответствует схеме. Сохранность суммы после новой поставки проверяется
     * отдельно.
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
     * Unit (контракт v1). Покупатель хочет три единицы товара в корзине версии 0. По схеме сверяем, как
     * передать итоговое количество и версию. Заменил ли магазин количество или прибавил три, покажет чтение
     * корзины после записи.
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
     * Unit (контракт v1). Покупатель оформляет корзину версии 1. Сверяем со схемой тело запроса, в котором
     * указана только версия. Ключ повтора передаётся отдельно в заголовке, а сумму рассчитывает магазин.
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
     * Unit (контракт v1). Магазин принял заявку, но ещё не отправил сообщение в Kafka. Проверяем, что для
     * PENDING схема допускает ответ без даты публикации. Саму очередь в этом тесте не читаем.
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
     * Unit (контракт v1). Магазин сообщил об отправке заявки. Сверяем пример ответа PUBLISHED с датой
     * публикации. Чтение сообщения из Kafka проверяется отдельно.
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
     * Unit (контракт v1). Товара не хватило. Сверяем пример ошибки 409 INSUFFICIENT_STOCK со схемой, чтобы
     * проверить формат кода, объяснения и сведений о запросе. Остатки при этом не меняем.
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
     * Unit (контракт v1). Товар распродан, но карточка остаётся в каталоге. В примере ответа меняем остаток на
     * ноль. Схема должна принять такую карточку. Доступность кнопки проверяем в браузере.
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
     * Unit (контракт v1). В примере каталога указываем остаток −1. Схема должна запретить отрицательное
     * количество. Одновременную покупку последней единицы проверяем в двух транзакциях.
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
     * Unit (контракт v1). Клиент добавил к запросу оформления свою сумму 0,01 ₽. Схема должна отклонить лишнее
     * поле totalAmount. Итог покупки определяет магазин.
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
     * Unit (контракт v1). Клиент отправил запрос оформления без версии корзины. Удаляем из примера только
     * expectedCartVersion и ждём ошибку схемы. Сравнение с текущей версией в магазине проверяется отдельно.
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
     * Unit (контракт v1). Заявка отмечена как опубликованная, но в ответе нет времени публикации. Убираем
     * publishedAt и проверяем, что схема отклонит такой ответ для PUBLISHED.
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
     * Unit (контракт v1). Заявка ещё ждёт отправки, а в ответе уже указано время публикации. Добавляем
     * publishedAt в пример PENDING и проверяем, что схема запрещает это сочетание.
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
     * Unit (контракт v1). Склад сообщил о проведении поставки, но не указал цену продажи. Удаляем salePrice из
     * одной строки и проверяем, что схема запрещает такой ответ для POSTED.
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
     * Unit (контракт v1). У оформленной корзины должен быть номер заявки. Убираем submissionId из примера
     * SUBMITTED и проверяем, что схема отклонит ответ без ссылки на покупку.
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
     * Unit (контракт v1). Поставщик указал количество −1. Сверяем одни и те же данные с двумя схемами.
     * Принимать такую поставку нельзя, но в ответе REJECTED нужно показать исходную ошибку поставщика.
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
     * Unit (контракт v1). Из ответа REJECTED убираем исходные данные поставки. Схема должна потребовать
     * rejectedPayload, чтобы поставщик мог найти ошибку в том, что отправил.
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
     * Unit (контракт v1). У поставки в ожидании расчёта не осталось ни одной строки. Проверяем на пустом
     * списке, что схема не разрешает WAITING_PRICING, когда рассчитывать цену не для чего.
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
     * Unit (контракт v1). Склад запрашивает тариф по категории товара из поставки. Сверяем перечни категорий в
     * модели и схеме и проверяем ссылку в OpenAPI. Так обнаружим категорию, допустимую в поставке, но
     * неизвестную при запросе ставки.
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
     * Unit (контракт v1). В OpenAPI поля запросов и ответов ссылаются на отдельный файл схем. Проверяем версию
     * документа и каждую ссылку. Если определение переименовали только в одном файле, увидим расхождение.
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
     * Unit (контракт v1). Читаем OpenAPI вместе с файлами схем. Если парсер не сможет собрать из них единое
     * описание API, он сообщит об ошибке ещё до запуска сервисов.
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
     * Unit (контракт v1). Клиенту нужно знать, как повторить оформление и какой ответ означает принятие заявки.
     * В OpenAPI проверяем обязательный заголовок Idempotency-Key и код 202 вместо 200. Ответ самого магазина
     * проверяет тест API.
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
