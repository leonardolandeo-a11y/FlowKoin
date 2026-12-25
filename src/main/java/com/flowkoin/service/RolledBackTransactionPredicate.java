package com.flowkoin.service;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.resilience.retry.MethodRetryPredicate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.lang.reflect.Method;
import java.sql.SQLException;

/**
 * Accepts only failures after which PostgreSQL has certainly rolled back, so
 * that a new attempt cannot duplicate a financial operation.
 */
class RolledBackTransactionPredicate implements MethodRetryPredicate {

    private static final String SERIALIZATION_FAILURE = "40001";
    private static final String DEADLOCK_DETECTED = "40P01";
    private static final String IDEMPOTENCY_CONSTRAINT =
            "uk_transactions_user_idempotency_key";

    @Override
    public boolean shouldRetry(Method method, Throwable failure) {

        // Still active here means the caller owns the transaction. It is
        // already aborted, and only the caller can start it again.
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return false;
        }

        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {

            if (cause instanceof ConstraintViolationException violation
                    && IDEMPOTENCY_CONSTRAINT.equals(violation.getConstraintName())) {
                return true;
            }

            if (cause instanceof SQLException exception
                    && (SERIALIZATION_FAILURE.equals(exception.getSQLState())
                    || DEADLOCK_DETECTED.equals(exception.getSQLState()))) {
                return true;
            }
        }

        return false;
    }
}
