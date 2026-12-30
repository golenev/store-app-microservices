package com.shop.store.repository.jpa;

import com.shop.store.entity.AdminUser;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** Доступ к учётным записям для проверки входа и первого запуска на новой базе. */
public interface AdminUserRepository extends Repository<AdminUser, String> {
    /** Возвращает запись по точному логину или пустой результат для неизвестного пользователя. */
    Optional<AdminUser> findById(String username);

    /** Создаёт первого администратора в своей транзакции. При одновременном запуске сохраняет первый хеш. */
    @Transactional
    @Modifying
    @Query(value = "INSERT INTO admin_users(username, password_hash) VALUES ('admin', ?1) ON CONFLICT DO NOTHING",
            nativeQuery = true)
    void createAdmin(String passwordHash);
}
