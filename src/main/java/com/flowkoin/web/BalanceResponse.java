package com.flowkoin.web;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flowkoin.service.AccountBalance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

record BalanceResponse(
        UUID accountId,
        LocalDate date,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
        String currency
) {
    static BalanceResponse from(AccountBalance balance) {
        return new BalanceResponse(
                balance.accountId(), balance.date(), balance.amount(), balance.currency()
        );
    }
}
