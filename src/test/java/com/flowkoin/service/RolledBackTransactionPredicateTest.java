package com.flowkoin.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;

class RolledBackTransactionPredicateTest {

    private final RolledBackTransactionPredicate predicate = new RolledBackTransactionPredicate();

    private static Exception failure(String sqlState) {
        return new CannotAcquireLockException("test", new SQLException("test", sqlState));
    }

    @AfterEach
    void cleanUp() {
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void shouldRetryOnlyCertainRollbacks() {
        assertTrue(predicate.shouldRetry(null, failure("40P01")));
        assertTrue(predicate.shouldRetry(null, failure("40001")));
        assertFalse(predicate.shouldRetry(null, failure("55P03")), "lock timeout");
        assertFalse(predicate.shouldRetry(null, failure("08006")), "outcome of a lost connection is unknown");
        assertFalse(predicate.shouldRetry(null, new IllegalStateException()));
    }

    @Test
    void shouldNotRetryInsideCallerTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        assertFalse(predicate.shouldRetry(null, failure("40P01")));
    }
}
