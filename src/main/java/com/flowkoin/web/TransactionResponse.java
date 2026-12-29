package com.flowkoin.web;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.model.transaction.TransactionType;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

record TransactionResponse(
        UUID id,
        TransactionType type,
        TransactionStatus status,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
        String currency,
        LocalDate transactionDate,
        @Schema(types = {"string", "null"}) String description,
        UUID accountId,
        @Schema(types = {"string", "null"}) UUID destinationAccountId,
        @Schema(types = {"string", "null"}) UUID categoryId,
        Instant createdAt,
        Long version,
        @Schema(types = {"string", "null"}) Instant confirmedAt,
        @Schema(types = {"string", "null"}) Instant cancelledAt,
        @Schema(types = {"string", "null"}) String cancellationReason,
        @Schema(types = {"string", "null"}) Instant reversedAt,
        @Schema(types = {"string", "null"}) String reversalReason
) {
    // Accounts and category are lazy and the session is closed: only their IDs
    // can be read here. A name would need a join in the query.
    static TransactionResponse from(Transaction transaction) {
        return new TransactionResponse(
                transaction.getId(), transaction.getType(), transaction.getStatus(),
                transaction.getAmount(), transaction.getCurrency(),
                transaction.getTransactionDate(), transaction.getDescription(),
                transaction.getAccount().getId(),
                transaction.getDestinationAccount() == null
                        ? null : transaction.getDestinationAccount().getId(),
                transaction.getCategory() == null ? null : transaction.getCategory().getId(),
                transaction.getCreatedAt(), transaction.getVersion(),
                transaction.getConfirmedAt(),
                transaction.getCancelledAt(), transaction.getCancellationReason(),
                transaction.getReversedAt(), transaction.getReversalReason()
        );
    }
}
