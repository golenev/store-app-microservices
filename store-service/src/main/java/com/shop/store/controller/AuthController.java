package com.shop.store.controller;

import com.shop.security.ShopJwt;
import com.shop.store.exception.ShopException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/** Выпускает JWT после проверки пароля. Браузер и клиент REST получают его разными способами. */
@RestController
@RequestMapping("/auth")
public class AuthController {
    private final AuthenticationManager authentication;
    private final ShopJwt tokens;
    private final boolean secure;

    /** Подключает проверку пароля, выпуск токенов и признак передачи cookie только по HTTPS. */
    public AuthController(AuthenticationManager authentication, ShopJwt tokens,
                          @Value("${SHOP_SECURE_COOKIE:false}") boolean secure) {
        this.authentication = authentication;
        this.tokens = tokens;
        this.secure = secure;
    }

    /** Возвращает маскированное значение для заголовка X-XSRF-TOKEN. JWT в ответ не входит. */
    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken csrf) {
        return Map.of("token", csrf.getToken());
    }

    /** После успешной проверки выдаёт браузеру HttpOnly cookie. Тело ответа не содержит пароль или токен. */
    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Void> login(@RequestBody Map<String, String> credentials) {
        String token = authenticate(credentials);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie(token, ShopJwt.ADMIN_LIFETIME)).build();
    }

    /** Возвращает токен для заголовка Authorization клиенту REST. Не изменяет cookie открытого сайта. */
    @PostMapping(value = "/token", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> token(@RequestBody Map<String, String> credentials) {
        return Map.of("accessToken", authenticate(credentials), "tokenType", "Bearer",
                "expiresIn", ShopJwt.ADMIN_LIFETIME.toSeconds());
    }

    /** Удаляет браузерную cookie, в том числе после истечения JWT. Ранее скопированный токен живёт до exp. */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout() {
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO)).build();
    }

    /** Проверяет логин и пароль. Возвращает одинаковый отказ для неизвестной, заблокированной записи и неверного пароля. */
    private String authenticate(Map<String, String> credentials) {
        String login = credentials.get("username");
        String password = credentials.get("password");
        if (login == null || login.isBlank() || login.length() > 64 || password == null || password.isBlank()
                || password.getBytes(StandardCharsets.UTF_8).length > 72) throw rejected();
        try {
            var user = authentication.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(login, password));
            return tokens.admin(user.getName());
        } catch (AuthenticationException failure) {
            throw rejected();
        }
    }

    /** Возвращает безопасную для показа ошибку входа без исходных данных пользователя. */
    private ShopException rejected() {
        return new ShopException(401, "UNAUTHORIZED", "Вход не выполнен");
    }

    /** Формирует cookie сайта с заданным сроком. Нулевой срок удаляет её с тем же путём. */
    private String cookie(String value, Duration lifetime) {
        return ResponseCookie.from("SHOP_ACCESS", value).path("/").sameSite("Strict")
                .httpOnly(true).secure(secure).maxAge(lifetime).build().toString();
    }
}
