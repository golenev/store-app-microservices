package com.shop.warehouse.config;

import com.shop.security.ShopJwt;
import com.shop.security.ShopSecurity;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/** Все операции с поставками, включая ручной повтор расчёта, требуют JWT администратора. */
@Configuration
@Import(ShopJwt.class)
public class WarehouseSecurity {
    /** Проверяет Bearer независимо от точки входа. Прямой вызов порта WAREHOUSE подчиняется тем же правам. */
    @Bean
    SecurityFilterChain warehouseAccess(HttpSecurity http, ShopJwt tokens) throws Exception {
        ShopSecurity.api(http, tokens);
        http.authorizeHttpRequests(access -> access
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                .anyRequest().hasRole("ADMIN"));
        return http.build();
    }
}
