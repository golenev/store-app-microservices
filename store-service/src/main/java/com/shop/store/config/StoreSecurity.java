package com.shop.store.config;

import com.shop.security.ShopJwt;
import com.shop.security.ShopSecurity;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;

import java.io.IOException;
import java.util.Set;

/** Единый вход на страницы STORE и проверка прав до изменения корзины или публикации поставки. */
@Configuration
@Import(ShopJwt.class)
public class StoreSecurity {
    private static final Set<String> PAGES = Set.of("/", "/index.html", "/products.html", "/send-to-kafka.html");
    private static final Set<String> PUBLIC = Set.of("/login.html", "/login.js", "/shop.css",
            "/auth/csrf", "/auth/login", "/auth/token", "/auth/logout");
    private final DefaultBearerTokenResolver bearer = new DefaultBearerTokenResolver();

    /** Создаёт общий алгоритм для первичного сохранения пароля и последующих проверок при входе. */
    @Bean
    PasswordEncoder passwords() {
        return new BCryptPasswordEncoder(12);
    }

    /** Проверяет имя, состояние учётной записи и пароль через единственный источник пользователей STORE. */
    @Bean
    AuthenticationManager authenticationManager(UserDetailsService users, PasswordEncoder passwords) {
        var provider = new DaoAuthenticationProvider();
        provider.setUserDetailsService(users);
        provider.setPasswordEncoder(passwords);
        return new ProviderManager(provider);
    }

    /**
     * Закрывает страницы и API для всех, кроме администратора. Требует CSRF при входе через браузер,
     * выходе и изменениях по cookie. Явный Bearer не использует автоматически отправляемые браузером данные.
     */
    @Bean
    SecurityFilterChain storeAccess(HttpSecurity http, ShopJwt tokens,
                                    @Value("${SHOP_SECURE_COOKIE:false}") boolean secure) throws Exception {
        var csrf = new CookieCsrfTokenRepository();
        csrf.setCookieCustomizer(cookie -> cookie.path("/").sameSite("Strict").secure(secure));
        ShopSecurity.configure(http, tokens, this::resolve, (req, res, failure) -> requireLogin(req, res));
        http.csrf(config -> config.csrfTokenRepository(csrf).requireCsrfProtectionMatcher(this::needsCsrf))
                .headers(headers -> headers.contentSecurityPolicy(policy -> policy.policyDirectives(
                        "default-src 'self'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'")))
                .authorizeHttpRequests(access -> access
                        .requestMatchers(HttpMethod.GET, "/login.html", "/login.js", "/shop.css", "/auth/csrf",
                                "/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/auth/login", "/auth/token", "/auth/logout").permitAll()
                        .anyRequest().hasRole("ADMIN"));
        return http.build();
    }

    /** Игнорирует старый JWT на форме входа и проверке готовности. При явном заголовке не подставляет cookie. */
    private String resolve(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (PUBLIC.contains(path) || path.equals("/actuator/health") || path.startsWith("/actuator/health/")) return null;
        if (request.getHeader("Authorization") != null) return bearer.resolve(request);
        return accessCookie(request);
    }

    /** Извлекает JWT из cookie сайта или возвращает null, если браузер ещё не входил или срок уже истёк. */
    private String accessCookie(HttpServletRequest request) {
        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if ("SHOP_ACCESS".equals(cookie.getName()) && !cookie.getValue().isBlank()) return cookie.getValue();
            }
        }
        return null;
    }

    /** Защищает операции, использующие или меняющие cookie. Выдача токена для REST не изменяет браузерный вход. */
    private boolean needsCsrf(HttpServletRequest request) {
        if (!CsrfFilter.DEFAULT_CSRF_MATCHER.matches(request)) return false;
        return switch (request.getRequestURI()) {
            case "/auth/login", "/auth/logout" -> true;
            case "/auth/token" -> false;
            default -> request.getHeader("Authorization") == null && accessCookie(request) != null;
        };
    }

    /** Для известных страниц запоминает безопасный путь возврата. Клиент API всегда получает JSON и HTTP 401. */
    private void requireLogin(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String path = request.getRequestURI();
        if ("GET".equals(request.getMethod()) && PAGES.contains(path)) {
            response.sendRedirect("/login.html?next=" + path);
        } else {
            ShopSecurity.unauthorized(request, response);
        }
    }
}
