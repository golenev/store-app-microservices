package com.shop.store.dto;

import java.util.List;

/**
 * Открытые настройки страниц магазина.
 *
 * @param warehouseBaseUrl адрес API приёмки, доступный браузеру
 * @param stores магазины в порядке отображения
 */
public record UiSettings(String warehouseBaseUrl, List<StoreOption> stores) { }
