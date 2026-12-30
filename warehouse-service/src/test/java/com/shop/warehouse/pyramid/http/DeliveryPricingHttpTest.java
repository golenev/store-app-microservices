package com.shop.warehouse.pyramid.http;

import com.shop.security.ShopJwt;
import com.shop.warehouse.model.ProductType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shop.warehouse.client.TariffClient;
import com.shop.warehouse.codec.DeliveryCodec;
import com.shop.warehouse.dto.Line;
import com.shop.warehouse.exception.DeliveryException;
import com.shop.warehouse.model.PricingWork;
import com.shop.warehouse.service.DeliveryPricingService;
import com.shop.warehouse.service.DeliveryService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@Tag("component-integration")
class DeliveryPricingHttpTest {
    private final ShopJwt tokens = new ShopJwt(java.util.Base64.getEncoder().encodeToString(new byte[32]));
    /**
     * Component-Integration. Два товара закупили по 100 ₽. На первый запрос HTTP-сервер возвращает наценку
     * 20%, на второй 30%. Сверяем оба запроса, цены 120 и 130 ₽ и версии тарифов 1 и 2. С подменой клиента не
     * заметим, если он возьмёт для обоих товаров первую ставку и отправит всего один запрос.
     */
    @Test
    @DisplayName("При одинаковых условиях склад запрашивает наценку отдельно для каждого товара")
    void requestsQuoteForEachLine() throws IOException {
        var first = new Line("L-1", UUID.randomUUID().toString(), ProductType.NON_FOOD, "Мыло", "Жидкое", 10, "100.00", "RUB", null, null, null, null);
        var second = new Line("L-2", UUID.randomUUID().toString(), ProductType.NON_FOOD, "Мыло", "Твёрдое", 10, "100.00", "RUB", null, null, null, null);
        var work = new PricingWork("S-1", "D-1", "MOSCOW", UUID.randomUUID(), 1, List.of(first, second));
        var deliveries = mock(DeliveryService.class);
        when(deliveries.claimPricing()).thenReturn(Optional.of(work));
        when(deliveries.renew(work)).thenReturn(true);

        var requests = new AtomicInteger();
        var queries = new ConcurrentLinkedQueue<String>();
        var credentials = new ConcurrentLinkedQueue<String>();
        var ruleId = UUID.randomUUID();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/tariffs/quote", exchange -> {
            try (exchange) {
                int version = requests.incrementAndGet();
                queries.add(exchange.getRequestURI().getQuery());
                credentials.add(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] json = """
                        {"markupRate":"%s","tariffRuleId":"%s","tariffVersion":%d}
                        """.formatted(version == 1 ? "0.20" : "0.30", ruleId, version).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders("GET".equals(exchange.getRequestMethod()) ? 200 : 405, json.length);
                exchange.getResponseBody().write(json);
            }
        });
        server.start();
        try {
            var client = new TariffClient(new DeliveryCodec(new ObjectMapper()), "http://127.0.0.1:" + server.getAddress().getPort(), tokens);
            new DeliveryPricingService(deliveries, client).priceOne();
        } finally {
            server.stop(0);
        }

        assertThat(requests.get()).isEqualTo(2);
        assertThat(credentials).hasSize(2);
        for (String credential : credentials) {
            assertThat(credential).startsWith("Bearer ");
            var jwt = tokens.decoder().decode(credential.substring(7));
            assertThat(jwt.getSubject()).isEqualTo("warehouse-service");
            assertThat(jwt.getClaimAsStringList("roles")).containsExactly("PRICING");
        }
        for (String query : queries) {
            assertThat(query.split("&")).containsExactlyInAnyOrder("cityId=MOSCOW", "productType=NON_FOOD",
                    "purchasePrice=100.00", "currency=RUB");
        }
        verify(deliveries).post(eq(work), assertArg(lines -> {
            assertThat(lines).extracting(Line::salePrice).containsExactly("120.00", "130.00");
            assertThat(lines).extracting(Line::tariffVersion).containsExactly(1L, 2L);
            assertThat(lines).extracting(Line::tariffRuleId).containsExactly(ruleId, ruleId);
        }));
    }

    /**
     * Ц2. Component-Integration. При закупке за 100,05 ₽ локальный HTTP-сервер возвращает наценку 10%. Клиент
     * склада должен округлить 110,055 ₽ до 110,06 ₽. Если подменить клиента готовой ценой, пропустим ошибку,
     * при которой он отбрасывает половину копейки и возвращает 110,05 ₽.
     */
    @Test
    void roundsHalfACopeckAfterReadingQuote() throws IOException {
        var line = new Line("L-1", UUID.randomUUID().toString(), ProductType.FROZEN_FOOD,
                "Ягоды", "", 1, "100.05", "RUB", null, null, null, null);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/tariffs/quote", exchange -> {
            try (exchange) {
                byte[] json = """
                        {"markupRate":"0.10","tariffRuleId":"b3000000-0000-4000-8000-000000000033","tariffVersion":1}
                        """.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, json.length);
                exchange.getResponseBody().write(json);
            }
        });
        server.start();
        try {
            var client = new TariffClient(new DeliveryCodec(new ObjectMapper()), "http://127.0.0.1:" + server.getAddress().getPort(), tokens);
            assertThat(client.price(line, "MOSCOW").salePrice()).isEqualTo("110.06");
        } finally {
            server.stop(0);
        }
    }

    /**
     * Ц5. Component-Integration. Локальный HTTP-сервер возвращает 404, 409, 503 или 200 без данных о тарифе.
     * Проверяем, что клиент различает отсутствие ставки и конфликт, а в двух последних случаях сообщает о сбое
     * сервиса. С готовыми исключениями вместо клиента не заметим, если он примет пустой ответ 200 за
     * действующий тариф.
     *
     * @param status статус ответа с телом {}
     * @param code ожидаемый код ошибки приёмки
     */
    @ParameterizedTest
    @CsvSource({"404, TARIFF_NOT_FOUND", "409, TARIFF_AMBIGUOUS", "503, DEPENDENCY_UNAVAILABLE",
            "200, DEPENDENCY_UNAVAILABLE"})
    void translatesQuoteErrors(int status, String code) throws IOException {
        var line = new Line("L-1", UUID.randomUUID().toString(), ProductType.NON_FOOD,
                "Мыло", "", 1, "100.00", "RUB", null, null, null, null);
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/tariffs/quote", exchange -> {
            try (exchange) {
                byte[] json = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, json.length);
                exchange.getResponseBody().write(json);
            }
        });
        server.start();
        try {
            var client = new TariffClient(new DeliveryCodec(new ObjectMapper()), "http://127.0.0.1:" + server.getAddress().getPort(), tokens);
            assertThatThrownBy(() -> client.price(line, "SPB"))
                    .isInstanceOfSatisfying(DeliveryException.class, error -> assertThat(error.code()).isEqualTo(code));
        } finally {
            server.stop(0);
        }
    }
}
