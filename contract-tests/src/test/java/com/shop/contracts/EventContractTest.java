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

/**
 * Сверяем примеры сообщений о поставке и покупке со схемой. Проверяем, какие данные сохраняет тестовая
 * модель при чтении и записи JSON. Сервисы и Kafka не запускаем.
 */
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
     * Unit (контракт v1). Поставщик сообщает о десяти единицах товара. Преобразуем пример DeliveryReceived в
     * тестовую модель и обратно в JSON. Сравнение с оригиналом покажет, если при чтении или записи потеряются
     * номер события, время события или данные поставки.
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
     * Unit (контракт v1). Склад передаёт магазину товар по 120 ₽. Читаем пример GoodsPosted и записываем его
     * обратно в JSON. Сравнение с оригиналом покажет, если тестовая модель сохранила цену, но потеряла номер
     * приёмки или ставку. По одной цене этого не заметить.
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
     * Unit (контракт v1). Магазин сообщает о покупке на 360 ₽. Читаем и заново записываем пример
     * OrderSubmitted. Если модель потеряет номер заявки, исказит время или изменит состав покупки, итоговый
     * JSON не совпадёт с исходным.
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
     * Unit (контракт v1). В поставке указаны название «Мыло» и цена «100.00». Читаем данные товара и записываем
     * их обратно в JSON. Так обнаружим потерю букв в названии, копеек в цене, кода или категории товара ещё до
     * отправки сообщения.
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
     * Unit (контракт v1). Для каждой категории записываем строку поставки в JSON, сверяем со схемой и читаем
     * обратно. Если в модели есть категория, которой нет в схеме, увидим расхождение без запуска склада.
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
     * Unit (контракт v1). В поставке риса меняем только код товара. Проверяем, что схема отклоняет старый код,
     * сокращённый UUID и UUID с неверным символом. Если сначала преобразовать код в UUID, ошибку может вернуть
     * сам парсер, даже когда схема пропускает неверную запись.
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
     * Unit (контракт v1). Берём цену 9007199254740993.01. При переводе в число с плавающей точкой часть цифр
     * потеряется. Проверяем, что схема принимает строку и тестовая модель сохраняет все цифры при чтении и
     * записи.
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
     * Unit (контракт v1). У сообщения о поставке меняем версию с 1 на 2. Схема v1 должна его отклонить.
     * Проверка только правильного примера прошла бы, даже если схема разрешала любую версию.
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
     * Unit (контракт v1). В примере прихода меняем тип события с GoodsPosted на DeliveryReceived. Проверяем,
     * что схема GoodsPosted отклоняет такое сообщение. Одной проверки наличия поля eventType мало, ведь поле
     * осталось на месте.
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
     * Unit (контракт v1). Поставщик записал цену числом вместо строки. Для покупателя обе записи означают 100
     * ₽, а для обмена данными важен тип поля. Схема должна отклонить число.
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
     * Unit (контракт v1). В примере поставки меняем только цену. Проверяем, что схема отклоняет ноль,
     * отрицательную цену и неверную запись рублей и копеек. Если сначала преобразовать строку в число, можно
     * потерять разницу между правильной и ошибочной записью.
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
     * Unit (контракт v1). В строке поставки указываем 0 и −1. Схема должна отклонить оба значения. Если
     * проверить только отрицательное количество, можно пропустить поставку с нулём единиц.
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
     * Unit (контракт v1). Убираем deliverySequence из примера GoodsPosted. Схема должна отклонить сообщение без
     * номера приёмки. Без него магазин не сможет определить, какая поставка задаёт текущую цену.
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
     * Unit (контракт v1). Вместо UUID записываем в eventId произвольный текст. Передаём JSON прямо схеме. Если
     * сначала создать объект с полем UUID, ошибку обнаружит парсер, а отсутствие проверки в схеме останется
     * незамеченным.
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
     * Unit (контракт v1). Указываем несуществующую дату, время без часового пояса или со смещением вместо Z.
     * Проверяем запись времени в JSON, пока преобразование к UTC не скрыло исходный формат.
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
     * Unit (контракт v1). Добавляем лишнее поле рядом с номером и типом события. Проверяем, что схема отклонит
     * сообщение. При чтении в модель неизвестное поле может исчезнуть, и тогда до проверки дойдёт уже
     * правильный JSON.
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
     * Unit (контракт v1). Передаём парсеру оборванный JSON, повтор одного ключа и два документа подряд. Во всех
     * трёх случаях ждём ошибку чтения. После преобразования в объект повтор ключа уже можно не заметить.
     */
    @ParameterizedTest
    @ValueSource(strings = {"{", "{\"schemaVersion\":1,\"schemaVersion\":2}", "{} {}"})
    void rejectsMalformedOrAmbiguousJson(String input) {
        assertThrows(JsonProcessingException.class, () -> JSON.readTree(input));
    }
}
