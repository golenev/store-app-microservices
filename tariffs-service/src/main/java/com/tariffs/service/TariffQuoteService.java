package com.tariffs.service;

import com.tariffs.dto.QuoteRequest;
import com.tariffs.dto.QuoteResponse;
import org.springframework.stereotype.Service;

/** Проверяет параметры запроса до открытия транзакции чтения тарифных правил. */
@Service
public class TariffQuoteService {
    private final TariffRuleService rules;

    /**
     * Подключает проверку условий и выбор тарифа из PostgreSQL.
     *
     * @param rules операции с тарифными правилами
     */
    public TariffQuoteService(TariffRuleService rules) {
        this.rules = rules;
    }

    /**
     * Для каждого корректного запроса заново выбирает правило в отдельной транзакции чтения.
     * Если подходит несколько правил или ни одного, передаёт ошибку выбора в API.
     *
     * @param request тип товара, город, валюта и закупочная цена
     * @return наценка, UUID и версия выбранного правила
     */
    public QuoteResponse quote(QuoteRequest request) {
        rules.validateQuote(request);
        return rules.calculate(request);
    }
}
