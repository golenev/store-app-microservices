package com.shop.store.dto;

/**
 * Магазин для выбора в каталоге и форме поставщика.
 *
 * @param storeId идентификатор для запросов к STORE и WAREHOUSE
 * @param displayName название, которое видит пользователь
 */
public record StoreOption(String storeId, String displayName) { }
