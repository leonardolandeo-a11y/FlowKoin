package com.flowkoin.model.transaction;

import com.flowkoin.model.account.Account;
import com.flowkoin.model.account.AccountType;
import com.flowkoin.model.user.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

class TransactionStateTest {

    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");

    private static Transaction expense(TransactionStatus status) {

        User user = new User("Test", "test@example.com", "hash", "PEN");
        Account account = new Account(user, "Cash", AccountType.CASH, null, "PEN", BigDecimal.ZERO);

        return Transaction.movement(
                account, null, TransactionType.EXPENSE, BigDecimal.TEN, LocalDate.of(2026, 12, 5),
                null, null, TransactionSource.MANUAL, status
        );
    }

    @ParameterizedTest
    @CsvSource({
            "PENDING,PENDING,false", "PENDING,CONFIRMED,true", "PENDING,CANCELLED,true", "PENDING,REVERSED,false",
            "CONFIRMED,PENDING,false", "CONFIRMED,CONFIRMED,false", "CONFIRMED,CANCELLED,false", "CONFIRMED,REVERSED,true",
            "CANCELLED,PENDING,false", "CANCELLED,CONFIRMED,false", "CANCELLED,CANCELLED,false", "CANCELLED,REVERSED,false",
            "REVERSED,PENDING,false", "REVERSED,CONFIRMED,false", "REVERSED,CANCELLED,false", "REVERSED,REVERSED,false"
    })
    void shouldDefineEveryTransition(TransactionStatus from, TransactionStatus to, boolean allowed) {
        assertEquals(allowed, from.canTransitionTo(to));
    }

    @Test
    void shouldRecordConfirmationAndReversal() {

        Transaction transaction = expense(TransactionStatus.PENDING);
        assertNull(transaction.getConfirmedAt());

        transaction.confirm(NOW);
        transaction.reverse(NOW.plusSeconds(60), "  Duplicate  ");

        assertEquals(TransactionStatus.REVERSED, transaction.getStatus());
        assertEquals(NOW, transaction.getConfirmedAt());
        assertEquals(NOW.plusSeconds(60), transaction.getReversedAt());
        assertEquals("Duplicate", transaction.getReversalReason());
    }

    @Test
    void shouldLeaveTransactionUntouchedWhenReasonIsInvalid() {

        Transaction transaction = expense(TransactionStatus.PENDING);

        assertThrows(IllegalArgumentException.class, () -> transaction.cancel(NOW, " "));
        assertThrows(NullPointerException.class, () -> transaction.cancel(NOW, null));
        assertThrows(IllegalArgumentException.class, () -> transaction.cancel(NOW, "x".repeat(501)));

        assertEquals(TransactionStatus.PENDING, transaction.getStatus());
        assertNull(transaction.getCancelledAt());
    }

    @Test
    void shouldTimestampTransactionsCreatedAsConfirmed() {
        Transaction transaction = expense(TransactionStatus.CONFIRMED);
        assertEquals(transaction.getCreatedAt(), transaction.getConfirmedAt());
    }

    @ParameterizedTest
    @EnumSource(value = TransactionStatus.class, names = {"CANCELLED", "REVERSED"})
    void shouldRejectCreationInTerminalState(TransactionStatus status) {
        assertThrows(IllegalArgumentException.class, () -> expense(status));
    }

    @Test
    void shouldIdentifyRequestOnlyOnce() {

        Transaction transaction = expense(TransactionStatus.PENDING);
        transaction.identifyRequest("key", "a".repeat(64));

        assertThrows(IllegalStateException.class, () -> transaction.identifyRequest("other", "b".repeat(64)));
    }
}
