package com.shop.warehouse.messaging.dto;

import com.shop.warehouse.model.ProductType;
/**
 * Проверенная строка входящей поставки с количеством и закупочной ценой. Наценка и продажная цена ещё не
 * рассчитаны.
 *
 * @param lineId идентификатор строки внутри поставки
 * @param productId код продукта в полном формате UUID
 * @param productType категория товара для выбора наценки
 * @param shortName краткое название товара
 * @param description описание товара
 * @param quantity количество единиц товара
 * @param purchasePrice закупочная цена строкой с двумя знаками после точки
 * @param currency код валюты; в текущем контракте разрешён {@code RUB}
 */
public record InputLine(String lineId, String productId, ProductType productType, String shortName,
                            String description, int quantity, String purchasePrice, String currency) { }
