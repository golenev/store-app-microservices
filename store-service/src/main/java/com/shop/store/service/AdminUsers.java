package com.shop.store.service;

import com.shop.store.repository.jpa.AdminUserRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.env.Environment;
import org.springframework.security.core.userdetails.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;

/** Создаёт начальную запись один раз и перечитывает состояние пользователя из PostgreSQL при каждом входе. */
@Service
public class AdminUsers implements UserDetailsService, ApplicationRunner {
    private final AdminUserRepository users;
    private final PasswordEncoder passwords;
    private final Environment environment;

    /** Принимает хранилище, алгоритм хеширования и источник пароля первого запуска. */
    public AdminUsers(AdminUserRepository users, PasswordEncoder passwords, Environment environment) {
        this.users = users;
        this.passwords = passwords;
        this.environment = environment;
    }

    /** После миграций создаёт admin при его отсутствии. Существующие пароль и признак блокировки не меняет. */
    @Override
    public void run(ApplicationArguments arguments) {
        if (users.findById("admin").isPresent()) return;
        String password = environment.getRequiredProperty("SHOP_ADMIN_PASSWORD");
        if (password.isBlank() || password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalStateException("SHOP_ADMIN_PASSWORD требует от 12 символов до 72 байт UTF-8");
        }
        users.createAdmin(passwords.encode(password));
    }

    /** Загружает хеш пароля и признак блокировки по логину. У всех пользователей одна роль ADMIN. */
    @Override
    public UserDetails loadUserByUsername(String username) {
        var account = users.findById(username).orElseThrow(() -> new UsernameNotFoundException("Вход отклонён"));
        return User.withUsername(account.getUsername()).password(account.getPasswordHash())
                .disabled(!account.isEnabled()).roles("ADMIN").build();
    }
}
