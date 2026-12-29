package com.flowkoin.web;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.flowkoin.model.transaction.TransactionStatus;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

final class TransactionRequests {

    // PostgreSQL text cannot hold a null character.
    private static final String STORABLE = "[^\\x00]*";

    private TransactionRequests() {}

    // Narrower than the model: transfers have their own request, and nothing is
    // created cancelled or reversed.
    enum MovementType { INCOME, EXPENSE }

    enum InitialStatus {
        PENDING, CONFIRMED;

        TransactionStatus toModel() {
            return TransactionStatus.valueOf(name());
        }
    }

    record Movement(
            @NotNull MovementType type,
            @NotNull UUID accountId,
            UUID categoryId,
            @NotNull @Positive @Digits(integer = 15, fraction = 4) BigDecimal amount,
            @NotNull @CalendarDate LocalDate transactionDate,
            @Size(max = 500) @Pattern(regexp = STORABLE, message = "contains an invalid character")
            String description,
            @NotNull InitialStatus status
    ) {}

    record Transfer(
            @NotNull UUID accountId,
            @NotNull UUID destinationAccountId,
            @NotNull @Positive @Digits(integer = 15, fraction = 4) BigDecimal amount,
            @NotNull @CalendarDate LocalDate transactionDate,
            @Size(max = 500) @Pattern(regexp = STORABLE, message = "contains an invalid character")
            String description
    ) {}

    record Closing(@NotBlank @Size(max = 500) String reason) {}

    // The category must be sent, even as null: forgetting it would remove it.
    record Categorization(
            @JsonProperty(required = true) UUID categoryId,
            @NotNull @Min(0) Long version
    ) {}
}
