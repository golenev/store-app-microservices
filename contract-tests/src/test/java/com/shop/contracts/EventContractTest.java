package com.shop.contracts;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.shop.contracts.ContractSupport.JSON;
import static com.shop.contracts.ContractSupport.schema;
import static org.junit.jupiter.api.Assertions.*;

/** Проверяет формат явно заданных событий и тестовую сериализацию без запуска сервисов или Kafka. */
class EventContractTest {
    /** Тестовая оболочка события; не используется как модель работающих сервисов. */
    private record Envelope(String eventId, String eventType, int schemaVersion,
                            Instant occurredAt, String storeId, JsonNode payload) {
    }

    /** Тестовая позиция поставки сохраняет purchasePrice строкой при чтении и записи JSON. */
    private record DeliveryItem(String lineId, UUID productId, ProductType productType, String shortName,
                                String description, int quantity, String purchasePrice, String currency) {
    }

    /** Тестовые данные поставки объединяют идентификатор поставки и список позиций. */
    private record DeliveryPayload(String deliveryId, List<DeliveryItem> items) {
    }

    /**
     * Преобразует явно заданный DeliveryReceived в тестовую модель и обратно; JSON, идентификаторы и время UTC сохраняются.
     * Unit (контракт v1). Сравнение с исходным JSON покажет потерю полей в тестовой модели до обращения к брокеру.
     */
    @Test
    void deliveryReceivedEnvelopeRoundTripPreservesWireContract() throws Exception {
        JsonNode original = JSON.readTree("""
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
        Envelope dto = JSON.treeToValue(original, Envelope.class);
        JsonNode restored = JSON.valueToTree(dto);

        assertEquals(original, restored);
        assertTrue(schema(dto.eventType()).validate(restored).isEmpty());
        assertEquals(Instant.parse(original.path("occurredAt").asText()), dto.occurredAt());
    }

    /**
     * Преобразует явно заданный GoodsPosted в тестовую модель и обратно; JSON, идентификаторы и время UTC сохраняются.
     * Unit (контракт v1). Сверяем исходное событие с восстановленным. Производитель WAREHOUSE здесь не вызывается.
     */
    @Test
    void goodsPostedEnvelopeRoundTripPreservesWireContract() throws Exception {
        JsonNode original = JSON.readTree("""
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
        Envelope dto = JSON.treeToValue(original, Envelope.class);
        JsonNode restored = JSON.valueToTree(dto);

        assertEquals(original, restored);
        assertTrue(schema(dto.eventType()).validate(restored).isEmpty());
        assertEquals(Instant.parse(original.path("occurredAt").asText()), dto.occurredAt());
    }

    /**
     * Преобразует явно заданный OrderSubmitted в тестовую модель и обратно; JSON, идентификаторы и время UTC сохраняются.
     * Unit (контракт v1). Сравниваем представления одной заявки. Фактический состав события STORE виден только при
     * публикации.
     */
    @Test
    void orderSubmittedEnvelopeRoundTripPreservesWireContract() throws Exception {
        JsonNode original = JSON.readTree("""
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
        Envelope dto = JSON.treeToValue(original, Envelope.class);
        JsonNode restored = JSON.valueToTree(dto);

        assertEquals(original, restored);
        assertTrue(schema(dto.eventType()).validate(restored).isEmpty());
        assertEquals(Instant.parse(original.path("occurredAt").asText()), dto.occurredAt());
    }

    /**
     * Преобразует пример поставки в тестовую модель и обратно; денежная строка и русское название сохраняются.
     * Unit (контракт v1). Чтобы заметить порчу строки цены или названия, достаточно прочитать и записать образец.
     */
    @Test
    void supplierDtoPreservesDecimalStringAndProductMetadata() throws Exception {
        JsonNode event = JSON.readTree("""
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
        DeliveryPayload payload = JSON.treeToValue(event.path("payload"), DeliveryPayload.class);

        assertEquals(UUID.fromString("b1000000-0000-4000-8000-000000000001"), payload.items().getFirst().productId());
        assertEquals(ProductType.NON_FOOD, payload.items().getFirst().productType());
        assertEquals("100.00", payload.items().getFirst().purchasePrice());
        assertEquals(new BigDecimal("100.00"), new BigDecimal(payload.items().getFirst().purchasePrice()));
        assertEquals("Мыло", payload.items().getFirst().shortName());
        assertEquals(event.path("payload"), JSON.valueToTree(payload));
    }

    /**
     * Сериализует строку поставки каждой категории. Код категории и UUID должны пройти проверку
     * схемы и сохраниться при обратном чтении в типизированную модель.
     * Unit (контракт v1). Отдельно проверяем список разрешённых кодов и их запись моделью, без выбора тарифа.
     *
     * @param productType тип товара из перечня контракта
     */
    @ParameterizedTest
    @EnumSource(ProductType.class)
    void acceptsEachProductType(ProductType productType) throws Exception {
        DeliveryItem item = new DeliveryItem("L-1", UUID.fromString("b1000000-0000-4000-8000-000000000001"),
                productType, "Товар", "Позиция поставки", 10, "100.00", "RUB");
        JsonNode line = JSON.valueToTree(item);

        assertTrue(schema("DeliveryLine").validate(line).isEmpty());
        assertEquals(item, JSON.treeToValue(line, DeliveryItem.class));
    }

    /**
     * В строке с корректным UUID в верхнем регистре заменяет код на старый идентификатор,
     * сокращённый UUID или UUID с недопустимым символом. Схема должна отвергнуть замену.
     * Unit (контракт v1). Изменение только идентификатора изолирует требование схемы к формату UUID.
     *
     * @param productId некорректный код товара
     */
    @ParameterizedTest
    @ValueSource(strings = {"P-1", "1-1-1-1-1", "g1000000-0000-4000-8000-000000000001"})
    void rejectsMalformedProductIdentifier(String productId) throws Exception {
        ObjectNode line = (ObjectNode) JSON.readTree("""
                {
                  "lineId": "L-1",
                  "productId": "B1000000-0000-4000-8000-000000000001",
                  "productType": "DRY_FOOD",
                  "shortName": "Рис",
                  "description": "Длиннозёрный",
                  "quantity": 10,
                  "purchasePrice": "100.00",
                  "currency": "RUB"
                }
                """);
        var deliveryLine = schema("DeliveryLine");
        assertTrue(deliveryLine.validate(line).isEmpty());

        line.put("productId", productId);
        assertFalse(deliveryLine.validate(line).isEmpty());
    }

    /**
     * Подставляет большую денежную строку в поставку; схема принимает её, а тестовая модель сохраняет все цифры.
     * Unit (контракт v1). Строка за пределом точного представления целых выявляет преобразование в число в
     * тестовой модели.
     */
    @Test
    void preservesPriceBeyondFloatingPointIntegerPrecision() throws Exception {
        ObjectNode event = (ObjectNode) JSON.readTree("""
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
        ((ObjectNode) event.at("/payload/items/0")).put("purchasePrice", "9007199254740993.01");
        DeliveryPayload payload = JSON.treeToValue(event.path("payload"), DeliveryPayload.class);

        assertEquals("9007199254740993.01", payload.items().getFirst().purchasePrice());
        assertTrue(schema("DeliveryReceived").validate(event).isEmpty());
        assertEquals(event.path("payload"), JSON.valueToTree(payload));
    }

    /**
     * После замены schemaVersion на 2 схема v1 отклоняет событие поставки.
     * Unit (контракт v1). Подмена одного номера позволяет проверить ограничение версии без запуска получателя.
     */
    @Test
    void rejectsUnknownSchemaVersion() throws Exception {
        ObjectNode event = (ObjectNode) JSON.readTree("""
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
        event.put("schemaVersion", 2);
        assertFalse(schema("DeliveryReceived").validate(event).isEmpty());
    }

    /**
     * После замены типа GoodsPosted на DeliveryReceived схема GoodsPosted отклоняет событие.
     * Unit (контракт v1). Замена имени события выявляет слишком широкое описание типа в схеме.
     */
    @Test
    void rejectsWrongEventType() throws Exception {
        ObjectNode event = (ObjectNode) JSON.readTree("""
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
        event.put("eventType", "DeliveryReceived");
        assertFalse(schema("GoodsPosted").validate(event).isEmpty());
    }

    /**
     * После замены денежной строки числом схема отклоняет позицию поставки.
     * Unit (контракт v1). Только тип значения в примере отличает денежную строку от числа. Расчёт цены здесь не
     * нужен.
     */
    @Test
    void rejectsNumericPurchasePrice() throws Exception {
        ObjectNode event = (ObjectNode) JSON.readTree("""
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
        ((ObjectNode) event.at("/payload/items/0")).put("purchasePrice", 100.00);
        assertFalse(schema("DeliveryReceived").validate(event).isEmpty());
    }

    /**
     * Подставляет переданную некорректную цену в поставку; схема отклоняет ноль, отрицательные значения и неверный формат.
     * Unit (контракт v1). На готовых значениях проверяем пределы формата. Округление цены в приложении проверяется
     * отдельно.
     */
    @ParameterizedTest
    @ValueSource(strings = {"0.00", "-1.00", "100", "100.0", "100.001", "01.00", "NaN"})
    void rejectsInvalidPurchasePrice(String price) throws Exception {
        ObjectNode event = (ObjectNode) JSON.readTree("""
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
        ((ObjectNode) event.at("/payload/items/0")).put("purchasePrice", price);
        assertFalse(schema("DeliveryReceived").validate(event).isEmpty());
    }

    /**
     * Подставляет переданное нулевое или отрицательное количество; схема отклоняет поставку.
     * Unit (контракт v1). Одного поля достаточно для проверки нижней границы количества без приёмки товара.
     */
    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsNonPositiveDeliveryQuantity(int quantity) throws Exception {
        ObjectNode event = (ObjectNode) JSON.readTree("""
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
        ((ObjectNode) event.at("/payload/items/0")).put("quantity", quantity);
        assertFalse(schema("DeliveryReceived").validate(event).isEmpty());
    }

    /**
     * После удаления deliverySequence схема отклоняет GoodsPosted без порядка первой приёмки.
     * Unit (контракт v1). Проверяем обязательность поля. Порядок фактического применения приходов требует истории
     * в БД.
     */
    @Test
    void rejectsPostedEventWithoutImmutableSequence() throws Exception {
        ObjectNode event = (ObjectNode) JSON.readTree("""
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
        ((ObjectNode) event.path("payload")).remove("deliverySequence");
        assertFalse(schema("GoodsPosted").validate(event).isEmpty());
    }

    /**
     * После замены eventId некорректной строкой схема отклоняет событие по формату UUID.
     * Unit (контракт v1). Схема проверяет вид идентификатора. Повтор события с таким же номером требует истории.
     */
    @Test
    void rejectsMalformedEventIdentifier() throws Exception {
        ObjectNode event = (ObjectNode) JSON.readTree("""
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
        event.put("eventId", "not-a-uuid");
        assertFalse(schema("DeliveryReceived").validate(event).isEmpty());
    }

    /**
     * Подставляет переданное неверное время; схема отклоняет невозможную дату или значение без завершающего Z.
     * Unit (контракт v1). Достаточно текста даты и правил схемы, часы приложения здесь не участвуют.
     */
    @ParameterizedTest
    @ValueSource(strings = {"2026-02-30T10:00:00Z", "2026-10-03T10:00:00", "2026-10-03T10:00:00+03:00"})
    void rejectsInvalidOrNonUtcTimestamp(String timestamp) throws Exception {
        ObjectNode event = (ObjectNode) JSON.readTree("""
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
        event.put("occurredAt", timestamp);
        assertFalse(schema("DeliveryReceived").validate(event).isEmpty());
    }

    /**
     * После добавления неизвестного поля схема отклоняет оболочку события поставки.
     * Unit (контракт v1). Добавляем одно поле и проверяем закрытый перечень допустимых полей конверта.
     */
    @Test
    void rejectsUnknownEnvelopeField() throws Exception {
        ObjectNode event = (ObjectNode) JSON.readTree("""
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
        event.put("stockItemId", "supplier-must-not-create-store-inventory");
        assertFalse(schema("DeliveryReceived").validate(event).isEmpty());
    }

    /**
     * Разбирает переданный повреждённый JSON; ожидает исключение для неверного синтаксиса, повторного ключа или лишнего документа.
     * Unit (контракт v1). Ошибка обнаруживается при чтении исходной строки ещё до проверки полей по схеме.
     */
    @ParameterizedTest
    @ValueSource(strings = {"{", "{\"schemaVersion\":1,\"schemaVersion\":2}", "{} {}"})
    void rejectsMalformedOrAmbiguousJson(String input) {
        assertThrows(JsonProcessingException.class, () -> JSON.readTree(input));
    }
}
