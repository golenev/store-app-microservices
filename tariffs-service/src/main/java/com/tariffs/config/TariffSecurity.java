package com.tariffs.config;

import com.shop.security.ShopJwt;
import com.shop.security.ShopSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/** Разделяет полномочия администратора магазина и фонового расчёта цены WAREHOUSE. */
@Configuration
@Import(ShopJwt.class)
public class TariffSecurity {
    /** Служебный токен разрешает только запрос наценки. Чтение и изменение самих правил доступны ADMIN. */
    @Bean
    SecurityFilterChain tariffAccess(HttpSecurity http, ShopJwt tokens) throws Exception {
        ShopSecurity.api(http, tokens);
        http.authorizeHttpRequests(access -> access
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                .requestMatchers(HttpMethod.GET, "/tariffs/quote").hasAnyRole("PRICING", "ADMIN")
                .anyRequest().hasRole("ADMIN"));
        return http.build();
    }
}
