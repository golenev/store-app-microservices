package com.shop.store.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;

/** Учётная запись администратора. Пароль хранится только как хеш и не попадает в ответы API. */
@Entity
@Table(name = "admin_users")
@Getter
public class AdminUser {
    /** Уникальный логин, который становится именем субъекта в JWT. */
    @Id
    private String username;

    /** Хеш BCrypt с индивидуальной солью. */
    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    /** Запрет нового входа сохраняется при перезапуске приложения. */
    @Column(nullable = false)
    private boolean enabled;
}
