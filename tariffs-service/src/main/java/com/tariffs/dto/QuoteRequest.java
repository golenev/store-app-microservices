package com.tariffs.dto;

import com.tariffs.model.ProductType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import static com.tariffs.validation.TariffPatterns.*;

/**
 * Условия выбора тарифа: тип товара, город, валюта и положительная закупочная цена. Проверяются перед
 * чтением правил в PostgreSQL.
 *
 * @param productType категория товара для выбора правила
 * @param purchasePrice закупочная цена строкой с двумя знаками после точки
 * @param currency код валюты; в текущем контракте разрешён {@code RUB}
 * @param cityId идентификатор города, для которого выбирается тариф
 */
public record QuoteRequest(
            @NotNull ProductType productType,
            @NotBlank @Pattern(regexp = MONEY) String purchasePrice,
            @NotBlank @Pattern(regexp = "RUB") String currency,
            @NotBlank @Pattern(regexp = IDENTIFIER) String cityId) { }
