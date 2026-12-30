package com.shop.store.pyramid.module;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shop.security.ShopJwt;
import com.shop.store.config.ClockConfiguration;
import com.shop.store.config.StoreSecurity;
import com.shop.store.controller.AuthController;
import com.shop.store.controller.DeliveryGatewayController;
import com.shop.store.controller.UiSettingsController;
import com.shop.store.service.CartService;
import com.shop.store.service.DeliveryGateway;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Проверяет настоящую цепочку Spring Security. База учётных записей и склад здесь заменены локальными ответами. */
@Tag("component")
@WebMvcTest(controllers = {AuthController.class, UiSettingsController.class, DeliveryGatewayController.class},
        properties = "SHOP_JWT_SECRET=MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=")
@Import({StoreSecurity.class, ClockConfiguration.class})
class StoreSecurityTest {
    private static final String CREDENTIALS = """
            {"username":"admin","password":"test-password"}
            """;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired ShopJwt tokens;
    @MockBean UserDetailsService users;
    @MockBean CartService carts;
    @MockBean DeliveryGateway deliveries;

    /** Посетитель без JWT попадает на форму с путём возврата. API возвращает JSON и не вызывает склад. */
    @Test
    void guestCannotOpenPagesOrUseApi() throws Exception {
        for (String page : new String[]{"/index.html", "/products.html", "/send-to-kafka.html"}) {
            mvc.perform(get(page)).andExpect(status().isFound()).andExpect(redirectedUrl("/login.html?next=" + page));
        }
        mvc.perform(get("/ui/config")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        mvc.perform(post("/warehouse/technical/deliveries").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(deliveries, carts);
    }

    /** После входа одна cookie открывает настройки и поставку. Без CSRF публикации нет, выход удаляет cookie. */
    @Test
    void browserUsesSameLoginForShopAndDelivery() throws Exception {
        givenAdmin(true);
        var csrf = mvc.perform(get("/auth/csrf")).andExpect(status().isOk()).andReturn().getResponse();
        var xsrf = csrf.getCookie("XSRF-TOKEN");
        var header = mapper.readTree(csrf.getContentAsByteArray()).get("token").asText();
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON).content(CREDENTIALS))
                .andExpect(status().isForbidden());
        var login = mvc.perform(post("/auth/login").cookie(xsrf).header("X-XSRF-TOKEN", header)
                        .contentType(MediaType.APPLICATION_JSON).content(CREDENTIALS))
                .andExpect(status().isNoContent()).andExpect(content().string(""))
                .andExpect(cookie().httpOnly("SHOP_ACCESS", true)).andReturn().getResponse();
        var jwt = login.getCookie("SHOP_ACCESS");
        assertThat(login.getHeader("Set-Cookie")).contains("SameSite=Strict");
        mvc.perform(get("/ui/config").cookie(jwt)).andExpect(status().isOk());
        mvc.perform(post("/warehouse/technical/deliveries").cookie(jwt).contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isForbidden());
        verifyNoInteractions(deliveries);
        when(deliveries.publish(any(), eq(jwt.getValue()))).thenReturn(ResponseEntity.accepted().build());
        mvc.perform(post("/warehouse/technical/deliveries").cookie(jwt, xsrf).header("X-XSRF-TOKEN", header)
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isAccepted());
        verify(deliveries).publish(eq("{}".getBytes(java.nio.charset.StandardCharsets.UTF_8)), eq(jwt.getValue()));
        mvc.perform(post("/auth/logout").cookie(jwt, xsrf).header("X-XSRF-TOKEN", header))
                .andExpect(status().isNoContent()).andExpect(cookie().maxAge("SHOP_ACCESS", 0));
    }

    /** REST получает JWT без cookie. Рабочий токен склада и нечитаемый JWT не должны давать права администратора. */
    @Test
    void restChecksSignatureAndRole() throws Exception {
        givenAdmin(true);
        var response = mvc.perform(post("/auth/token").contentType(MediaType.APPLICATION_JSON).content(CREDENTIALS))
                .andExpect(status().isOk()).andExpect(cookie().doesNotExist("SHOP_ACCESS")).andReturn().getResponse();
        String jwt = mapper.readTree(response.getContentAsByteArray()).get("accessToken").asText();
        mvc.perform(get("/ui/config").header("Authorization", "Bearer " + jwt)).andExpect(status().isOk());
        mvc.perform(get("/ui/config").header("Authorization", "Bearer malformed")).andExpect(status().isUnauthorized());
        mvc.perform(get("/ui/config").header("Authorization", "Bearer " + tokens.pricing()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("ACCESS_DENIED"));
    }

    /** Неверный пароль и блокировка завершаются одинаковым отказом без выдачи токена. */
    @Test
    void rejectedLoginDoesNotDiscloseAccountState() throws Exception {
        givenAdmin(true);
        mvc.perform(post("/auth/token").contentType(MediaType.APPLICATION_JSON)
                        .content(CREDENTIALS.replace("test-password", "incorrect")))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.accessToken").doesNotExist());
        givenAdmin(false);
        mvc.perform(post("/auth/token").contentType(MediaType.APPLICATION_JSON).content(CREDENTIALS))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.accessToken").doesNotExist());
    }

    /** Подготавливает пользователя с хешем известного тестового пароля и указанным состоянием доступа. */
    private void givenAdmin(boolean enabled) {
        var password = new BCryptPasswordEncoder(4).encode("test-password");
        when(users.loadUserByUsername("admin")).thenReturn(User.withUsername("admin")
                .password(password).roles("ADMIN").disabled(!enabled).build());
    }
}
