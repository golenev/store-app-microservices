package com.tariffs.pyramid.module;

import com.shop.security.ShopJwt;
import com.tariffs.config.TariffSecurity;
import com.tariffs.controller.TariffRuleController;
import com.tariffs.service.TariffQuoteService;
import com.tariffs.service.TariffRuleService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Clock;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Проверяет права на расчёт и на управление правилами до вызова сервисного слоя. */
@Tag("component")
@WebMvcTest(controllers = TariffRuleController.class,
        properties = "SHOP_JWT_SECRET=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=")
@Import(TariffSecurity.class)
class TariffSecurityTest {
    @Autowired MockMvc mvc;
    @Autowired ShopJwt tokens;
    @MockBean Clock clock;
    @MockBean TariffRuleService rules;
    @MockBean TariffQuoteService quotes;

    /** Служебный JWT разрешает получение наценки, но не чтение правил и не удаление правила магазина. */
    @Test
    void warehouseCanOnlyQuote() throws Exception {
        String access = "Bearer " + tokens.pricing();
        mvc.perform(get("/tariffs/quote").header("Authorization", access).param("productType", "NON_FOOD")
                .param("purchasePrice", "100.00").param("currency", "RUB").param("cityId", "MOSCOW"))
                .andExpect(status().isOk());
        verify(quotes).quote(any());
        mvc.perform(get("/tariffs/rules").header("Authorization", access)).andExpect(status().isForbidden());
        mvc.perform(delete("/tariffs/rules/39e8858b-81b7-4874-ac2c-ed01b4cf84c5").header("Authorization", access))
                .andExpect(status().isForbidden());
        verifyNoInteractions(rules);
    }

    /** Проверяет, что список правил доступен администратору и закрыт анонимному клиенту. */
    @Test
    void rulesRequireAdmin() throws Exception {
        mvc.perform(get("/tariffs/rules")).andExpect(status().isUnauthorized());
        mvc.perform(get("/tariffs/rules").header("Authorization", "Bearer " + tokens.admin("admin")))
                .andExpect(status().isOk());
        verify(rules).list();
    }
}
