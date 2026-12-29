package com.flowkoin.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.flowkoin.model.account.AccountType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

final class AccountRequests {

    private AccountRequests() {}

    // Amounts should arrive as decimal strings. Extra decimals are rejected, never rounded.
    @Schema(name = "AccountCreation")
    record Creation(
            @NotBlank @Size(max = 100) String name,
            @NotNull AccountType type,
            @Schema(types = {"string", "null"}) @Size(max = 100) String institution,
            @NotBlank String currency,
            @NotNull @Digits(integer = 15, fraction = 4) BigDecimal openingBalance
    ) {}

    // The institution must be sent, even as null: forgetting it would clear it.
    @Schema(name = "AccountDetails")
    record Details(
            @NotBlank @Size(max = 100) String name,
            @JsonProperty(required = true) @Schema(types = {"string", "null"}) @Size(max = 100) String institution,
            @NotNull @Min(0) Long version
    ) {}
}
