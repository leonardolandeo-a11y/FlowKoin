package com.flowkoin.web;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flowkoin.model.account.Account;
import com.flowkoin.model.account.AccountType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

record AccountResponse(
        UUID id,
        String name,
        AccountType type,
        @Schema(types = {"string", "null"}) String institution,
        String currency,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal openingBalance,
        boolean active,
        Instant createdAt,
        Long version
) {
    static AccountResponse from(Account account) {
        return new AccountResponse(
                account.getId(), account.getName(), account.getType(), account.getInstitution(),
                account.getCurrency(), account.getOpeningBalance(), account.isActive(),
                account.getCreatedAt(), account.getVersion()
        );
    }
}
