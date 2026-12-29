package com.shop.store.controller;

import com.shop.store.dto.UiSettings;
import com.shop.store.service.CartService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.*;
import java.net.URI;

/**
 * Возвращает браузеру адрес WAREHOUSE, по которому интерфейс отправляет и читает поставки.
 * Обе страницы получают здесь же названия и идентификаторы магазинов из STORE.
 */
@RestController
public class UiSettingsController {
    private final String warehouseUrl;
    private final CartService carts;
    /**
     * Проверяет настроенный адрес WAREHOUSE: разрешены HTTP и HTTPS, запрещены имя пользователя, пароль,
     * параметры запроса и фрагмент адреса. Неверная настройка вызывает ошибку при создании контроллера.
     *
     * @param warehouseUrl HTTP-адрес WAREHOUSE для браузерного интерфейса
     * @param carts чтение доступных магазинов из STORE
     */
    public UiSettingsController(@Value("${shop.warehouse-public-url:http://localhost:6791}") String warehouseUrl,
                                CartService carts) {
        URI uri=URI.create(warehouseUrl);
        if(!("http".equals(uri.getScheme()) || "https".equals(uri.getScheme())) || uri.getHost()==null
                || uri.getUserInfo()!=null || uri.getQuery()!=null || uri.getFragment()!=null)
            throw new IllegalArgumentException("shop.warehouse-public-url must be a public HTTP(S) URL without credentials/query/fragment");
        this.warehouseUrl=warehouseUrl.replaceAll("/+$","");
        this.carts = carts;
    }
    /**
     * Возвращает адрес приёмки и список магазинов без параметров подключения к БД.
     *
     * @return публичный адрес WAREHOUSE для браузерного интерфейса и общий список магазинов
     */
    @GetMapping("/ui/config")
    public UiSettings config() { return new UiSettings(warehouseUrl, carts.storeOptions()); }
}
