package com.shop.warehouse.pyramid.module;

import com.shop.security.ShopJwt;
import com.shop.warehouse.codec.DeliveryCodec;
import com.shop.warehouse.config.WarehouseSecurity;
import com.shop.warehouse.controller.DeliveryController;
import com.shop.warehouse.service.DeliveryService;
import com.shop.warehouse.service.SupplierDeliveryService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Проверяет защиту прямого HTTP-входа WAREHOUSE независимо от работы формы и STORE. */
@Tag("component")
@WebMvcTest(controllers = DeliveryController.class,
        properties = "SHOP_JWT_SECRET=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=")
@Import(WarehouseSecurity.class)
class WarehouseSecurityTest {
    @Autowired MockMvc mvc;
    @Autowired ShopJwt tokens;
    @MockBean Clock clock;
    @MockBean DeliveryService deliveries;
    @MockBean DeliveryCodec codec;
    @MockBean SupplierDeliveryService supplier;

    /** Без токена и с правом только на расчёт ставки склад не передаёт тело поставки на публикацию. */
    @Test
    void publicationRequiresAdmin() throws Exception {
        mvc.perform(post("/technical/deliveries").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/technical/deliveries").header("Authorization", "Bearer " + tokens.pricing())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(supplier);
    }

    /** Проверяет, что после проверки Bearer исходное сообщение без изменений попадает в сервис поставщика. */
    @Test
    void adminCanPublish() throws Exception {
        String body = """
                {"storeId":"S-1"}
                """;
        mvc.perform(post("/technical/deliveries").header("Authorization", "Bearer " + tokens.admin("admin"))
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted());
        verify(supplier).publish(body);
    }
}
