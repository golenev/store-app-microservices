package com.shop.warehouse.dto;

import com.shop.warehouse.model.ProductType;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;

/**
 * Строка поставки с количеством и закупочной ценой. Наценка, правило, его версия и продажная цена
 * отсутствуют до успешного расчёта.
 *
 * @param lineId идентификатор строки внутри поставки
 * @param productId код продукта в полном формате UUID
 * @param productType категория товара для выбора наценки
 * @param shortName краткое название товара
 * @param description описание товара
 * @param quantity количество единиц товара
 * @param purchasePrice закупочная цена строкой с двумя знаками после точки
 * @param currency код валюты; в текущем контракте разрешён {@code RUB}
 * @param markupRate наценка как доля закупочной цены; {@code 0.20} означает 20 процентов
 * @param tariffRuleId идентификатор тарифного правила
 * @param tariffVersion версия применённого тарифного правила
 * @param salePrice рассчитанная продажная цена строкой с двумя знаками после точки
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Line(String lineId, String productId, ProductType productType, String shortName,
                       String description, int quantity, String purchasePrice, String currency,
                       String markupRate, UUID tariffRuleId, Long tariffVersion, String salePrice) { }
