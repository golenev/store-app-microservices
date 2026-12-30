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
     * Unit (контракт v1). В примере DeliveryReceived поставщик привёз десять кусков мыла по 100 ₽. Проверяем
     * по схеме всё сообщение. Если схема потребует цену продажи уже при отправке поставки, правильный пример
     * перестанет проходить. Цену продажи склад узнает позже.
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
     * Unit (контракт v1). Склад передаёт в GoodsPosted наценку «0.20» и цену «120.00». Проверяем эти строки в
     * составе примера по схеме. Расчёт 120 ₽ может быть верным, даже если схема по ошибке требует передавать
     * ставку числом.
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
     * Unit (контракт v1). Покупатель взял три куска мыла на 360 ₽. Передаём схеме пример OrderSubmitted
     * целиком. Если она разрешает поле totalAmount, но ошибочно запрещает сумму каждой строки lineTotal,
     * проверка одного итога этого не покажет. Доставку в Kafka проверяем отдельно.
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
     * Unit (контракт v1). Склад запрашивает наценку для товара за 100 ₽ в Москве. В примере есть категория,
     * цена, валюта и город. Если схема потребует ещё и номер конкретного магазина, она отклонит допустимый
     * запрос. Что склад отправляет по сети, проверяем отдельно.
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
     * Unit (контракт v1). В ответе на запрос наценки сверяем со схемой ставку «0.20», номер правила и версию
     * 1. В этом ответе поле версии называется tariffVersion, в самом правиле оно называется version. По
     * величине ставки путаницу в именах полей не заметить.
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
     * Unit (контракт v1). Для цен от 0 до 500 ₽ задаём наценку 20%. Проверяем пример запроса по схеме. Если
     * она требует заранее указать номер правила, создать новое правило по такому описанию нельзя. Номер
     * присваивает сервис.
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
     * Unit (контракт v1). В примере ответа на запрос одного правила есть UUID и версия 1. Проверяем ответ по
     * его собственной схеме. Если для ответа по ошибке взяли схему запроса на создание, та отклонит поля с
     * номером и версией.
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
     * Unit (контракт v1). В списке тарифов одно правило для Москвы. Проверяем по схеме ответ целиком. Если она
     * ожидает один объект вместо списка в поле items, проверка отдельного правила эту ошибку пропустит.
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
     * Unit (контракт v1). Сервис тарифов недоступен. Склад отложил расчёт цены на пять секунд. Если схема
     * потребует цену продажи уже в статусе WAITING_PRICING, она отклонит пример с причиной сбоя и временем
     * следующей попытки. Сам повтор здесь не запускаем.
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
     * Unit (контракт v1). Склад провёл поставку. Сверяем пример POSTED со схемой, включая время проведения и
     * цены продажи. Если для завершённой поставки схема всё ещё требует время следующей попытки, она отклонит
     * правильный ответ.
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
     * Unit (контракт v1). Склад отказал в приёмке, потому что поставщик дважды указал один товар. Проверяем по
     * схеме пример REJECTED. У него нет принятых строк, обе исходные строки видны в rejectedPayload. Общее
     * требование хотя бы одной принятой строки сделало бы такой ответ недопустимым.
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
     * Unit (контракт v1). Поставщик получил PUBLISHED с номерами события и поставки. Проверяем формат
     * подтверждения по схеме. Если она потребует номер приёмки, правильный пример не пройдёт. В момент
     * отправки склад мог ещё не получить товар.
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
     * Unit (контракт v1). В примере каталога десять кусков мыла по 120 ₽. Проверяем карточку по схеме ответа.
     * Если схема перепутает цену на витрине unitPrice с закупочной purchasePrice, правильная карточка не
     * пройдёт проверку.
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
     * Unit (контракт v1). В открытой корзине три куска мыла по 120 ₽. Сверяем пример OPEN со схемой ответа.
     * Если схема требует номер заявки ещё до оформления, она отклонит корзину даже при верной сумме 360 ₽.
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
     * Unit (контракт v1). Покупатель оформил корзину на 360 ₽. Проверяем по схеме пример SUBMITTED с номером
     * заявки. Если схема разрешает только поля открытой корзины, она отвергнет номер заявки. Сохранность суммы
     * при переоценке проверяем отдельно.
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
     * Unit (контракт v1). В новой корзине покупатель указывает три единицы товара. Сверяем со схемой запрос с
     * количеством 3 и версией 0. Если схема разрешает версии только с единицы, она отклонит первое изменение
     * корзины.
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
     * Unit (контракт v1). Покупатель оформляет корзину версии 1. Проверяем, что схема принимает тело запроса с
     * одной версией. Если по ошибке потребовать в нём ключ повтора, правильный запрос не пройдёт. Клиент
     * передаёт ключ в заголовке.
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
     * Unit (контракт v1). Магазин принял заявку, подтверждения отправки в Kafka ещё нет. Сверяем пример
     * PENDING со схемой. Если она требует publishedAt для любой заявки, то отклонит ответ без даты публикации,
     * а пример PUBLISHED пройдёт.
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
     * Unit (контракт v1). Магазин принял заявку и через секунду сообщил о её отправке. Сверяем пример
     * PUBLISHED с датами приёма и публикации. Если схема разрешает только поля ответа PENDING, она отвергнет
     * publishedAt. Само сообщение ищем в Kafka отдельно.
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
     * Unit (контракт v1). В продаже ничего не осталось, а покупатель запросил три единицы. Сверяем со схемой
     * пример ответа 409 INSUFFICIENT_STOCK. Один код 409 не покажет, что схема запрещает поле details со
     * сведениями о запрошенном и доступном количестве.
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
     * Unit (контракт v1). Товар распродан, но карточка остаётся в каталоге. В примере меняем остаток на ноль.
     * Схема должна принять карточку. Если для остатка ошибочно задать тот же минимум, что для количества в
     * поставке, ноль окажется запрещён.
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
     * Unit (контракт v1). В примере каталога меняем остаток на −1. Проверяем, что схема отклоняет
     * отрицательное количество. Примеры с нулём и положительным остатком пройдут, даже если ограничение снизу
     * вообще убрали.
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
     * Unit (контракт v1). Клиент добавил к запросу оформления свою сумму 0,01 ₽. Проверяем, что схема
     * отклоняет поле totalAmount. Если сначала прочитать запрос в объект с одной версией корзины, лишнее поле
     * можно потерять. Сумму должен определить магазин.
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
     * Unit (контракт v1). Клиент оформляет покупку без версии корзины. Удаляем из примера только
     * expectedCartVersion. Если поле случайно сделали необязательным, схема примет запрос. На примерах с
     * заполненной версией ошибку не заметим.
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
     * Unit (контракт v1). В примере опубликованной заявки удаляем publishedAt. Схема должна отклонить ответ
     * PUBLISHED. Даже самая строгая проверка формата даты не поможет, если схема разрешает вообще её не
     * указывать.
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
     * Unit (контракт v1). В примере PENDING указываем, когда заявку отправили, хотя она ещё ждёт отправки.
     * Схема должна отклонить такой ответ. Сама дата верна, ошибку заметим только при проверке связи
     * publishedAt со статусом.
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
     * Unit (контракт v1). Склад сообщил о проведении поставки без цены продажи. Удаляем salePrice из строки
     * POSTED и ждём отказ схемы. Проверка формата цены не покажет, что для проведённой поставки поле по ошибке
     * сделали необязательным.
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
     * SUBMITTED. Ждём отказ схемы. Если проверять только формат заполненного номера, можно пропустить ответ,
     * по которому покупатель не найдёт заявку.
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
     * rejectedPayload. Сообщение об ошибке осталось, поэтому проверка одной причины отказа пропустит потерю
     * данных поставщика.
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
     * Unit (контракт v1). В примере WAITING_PRICING оставляем пустой список товаров. Схема должна его
     * отклонить. Проверка каждой строки в отдельности пройдёт, ведь ни одной строки нет.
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
