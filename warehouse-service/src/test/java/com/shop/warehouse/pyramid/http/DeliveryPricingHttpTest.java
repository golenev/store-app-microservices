package com.shop.warehouse.pyramid.http;

import com.shop.warehouse.model.ProductType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shop.warehouse.client.TariffClient;
import com.shop.warehouse.codec.DeliveryCodec;
import com.shop.warehouse.dto.Line;
import com.shop.warehouse.model.PricingWork;
import com.shop.warehouse.service.DeliveryPricingService;
import com.shop.warehouse.service.DeliveryService;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class DeliveryPricingHttpTest {
    /**
     * У двух товаров одинаковые параметры тарифа, в каждой строке по 10 штук. Локальный HTTP-сервер
     * меняет ставку между запросами. За одну попытку WAREHOUSE должен запросить тариф дважды
     * и сохранить для каждой строки цену и версию именно её ответа.
     */
    @Test
    @DisplayName("WAREHOUSE запрашивает тариф каждой позиции даже при одинаковых условиях")
    void requestsQuoteForEachLine() throws IOException {
        var first = new Line("L-1", UUID.randomUUID().toString(), ProductType.NON_FOOD, "Мыло", "Жидкое", 10, "100.00", "RUB", null, null, null, null);
        var second = new Line("L-2", UUID.randomUUID().toString(), ProductType.NON_FOOD, "Мыло", "Твёрдое", 10, "100.00", "RUB", null, null, null, null);
        var work = new PricingWork("S-1", "D-1", "MOSCOW", UUID.randomUUID(), 1, List.of(first, second));
        var deliveries = mock(DeliveryService.class);
        when(deliveries.claimPricing()).thenReturn(Optional.of(work));
        when(deliveries.renew(work)).thenReturn(true);

        var requests = new AtomicInteger();
        var ruleId = UUID.randomUUID();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/tariffs/quote", exchange -> {
            try (exchange) {
                int version = requests.incrementAndGet();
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
            var client = new TariffClient(new DeliveryCodec(new ObjectMapper()), "http://127.0.0.1:" + server.getAddress().getPort());
            new DeliveryPricingService(deliveries, client).priceOne();
        } finally {
            server.stop(0);
        }

        assertThat(requests.get()).isEqualTo(2);
        verify(deliveries).post(eq(work), assertArg(lines -> {
            assertThat(lines).extracting(Line::salePrice).containsExactly("120.00", "130.00");
            assertThat(lines).extracting(Line::tariffVersion).containsExactly(1L, 2L);
        }));
    }
}
