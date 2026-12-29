package com.flowkoin.web;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.model.transaction.TransactionType;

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
        String description,
        UUID accountId,
        UUID destinationAccountId,
        UUID categoryId,
        Instant createdAt,
        Long version,
        Instant confirmedAt,
        Instant cancelledAt,
        String cancellationReason,
        Instant reversedAt,
        String reversalReason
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
