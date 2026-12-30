package com.shop.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationProvider;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationFilter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.AuthenticationEntryPoint;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;

/** Общие правила проверки JWT и безопасный формат отказа до вызова контроллера. */
public final class ShopSecurity {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Исключает создание экземпляров класса с общими настройками. */
    private ShopSecurity() { }

    /** Подключает к внутреннему API только явные Bearer-запросы. Cookie браузера здесь не авторизуют запрос. */
    public static void api(HttpSecurity http, ShopJwt tokens) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable);
        configure(http, tokens, new DefaultBearerTokenResolver(),
                (request, response, failure) -> unauthorized(request, response));
    }

    /**
     * Проверяет токен выбранного источника и переводит подписанные роли в права Spring без HTTP-сессии.
     * Явная установка фильтра оставляет проверку CSRF для запросов с cookie под контролем STORE.
     * При отсутствии входа или неверном токене вызывает переданный обработчик отказа.
     */
    public static void configure(HttpSecurity http, ShopJwt tokens, BearerTokenResolver resolver,
                                 AuthenticationEntryPoint entryPoint) throws Exception {
        var roles = new JwtGrantedAuthoritiesConverter();
        roles.setAuthoritiesClaimName("roles");
        roles.setAuthorityPrefix("ROLE_");
        var converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(roles);
        var provider = new JwtAuthenticationProvider(tokens.decoder());
        provider.setJwtAuthenticationConverter(converter);
        var filter = new BearerTokenAuthenticationFilter(new ProviderManager(provider));
        filter.setBearerTokenResolver(resolver);
        filter.setAuthenticationEntryPoint(entryPoint);
        http.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .exceptionHandling(errors -> errors.authenticationEntryPoint(entryPoint)
                        .accessDeniedHandler((request, response, failure) ->
                                error(request, response, 403, "ACCESS_DENIED", "Недостаточно прав")))
                .addFilter(filter);
    }

    /** Возвращает клиенту требование входа без исходного токена и деталей проверки подписи. */
    public static void unauthorized(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setHeader("WWW-Authenticate", "Bearer");
        error(request, response, 401, "UNAUTHORIZED", "Требуется вход");
    }

    /** Записывает отказ с кодом и путём без параметров запроса в общий JSON-формат сервисов. */
    private static void error(HttpServletRequest request, HttpServletResponse response, int status,
                              String code, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        JSON.writeValue(response.getOutputStream(), Map.of("timestamp", Instant.now().toString(),
                "status", status, "code", code, "message", message, "path", request.getRequestURI()));
    }
}
