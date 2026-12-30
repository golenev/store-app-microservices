package com.shop.warehouse.pyramid.module;

import com.shop.warehouse.client.TariffClient;
import com.shop.warehouse.dto.Failure;
import com.shop.warehouse.dto.Line;
import com.shop.warehouse.exception.DeliveryException;
import com.shop.warehouse.model.PricingWork;
import com.shop.warehouse.model.ProductType;
import com.shop.warehouse.service.DeliveryPricingService;
import com.shop.warehouse.service.DeliveryService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.Mockito.*;

/**
 * Проверяем, как склад обрабатывает поставку, если цену удалось рассчитать только для части товаров.
 */
@Tag("component")
class DeliveryPricingComponentTest {
    /**
     * Ц3. Component. Для мыла склад получил цену 121 ₽, а для риса тариф не нашёлся. Задаём эти ответы и
     * проверяем, что обработчик запросил повтор с причиной TARIFF_NOT_FOUND и не пытался провести одно мыло.
     * Проверка расчёта каждого товара по отдельности пропустит приёмку части поставки.
     */
    @Test
    void refusesPartialDeliveryWhenSecondQuoteFails() {
        var first = new Line("L-1", UUID.randomUUID().toString(), ProductType.NON_FOOD, "Мыло", "",
                1, "100.00", "RUB", null, null, null, null);
        var second = new Line("L-2", UUID.randomUUID().toString(), ProductType.DRY_FOOD, "Рис", "",
                2, "200.00", "RUB", null, null, null, null);
        var priced = new Line(first.lineId(), first.productId(), first.productType(), first.shortName(), "",
                1, "100.00", "RUB", "0.210000", UUID.randomUUID(), 1L, "121.00");
        var work = new PricingWork("S-2", "D-1", "SPB", UUID.randomUUID(), 1, List.of(first, second));
        var deliveries = mock(DeliveryService.class);
        var client = mock(TariffClient.class);
        when(deliveries.claimPricing()).thenReturn(Optional.of(work));
        when(deliveries.renew(work)).thenReturn(true);
        when(client.price(first, "SPB")).thenReturn(priced);
        when(client.price(second, "SPB")).thenThrow(new DeliveryException(404, "TARIFF_NOT_FOUND", "Нет тарифа"));

        new DeliveryPricingService(deliveries, client).priceOne();

        var order = inOrder(client, deliveries);
        order.verify(client).price(first, "SPB");
        order.verify(client).price(second, "SPB");
        order.verify(deliveries).failedPricing(work, new Failure("TARIFF_NOT_FOUND", "Нет тарифа"));
        verify(deliveries, never()).post(any(), any());
    }
}
