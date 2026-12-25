package com.flowkoin.service;

import org.springframework.resilience.annotation.Retryable;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * A balance-affecting operation. The retry wraps the transaction, so every
 * attempt is a new transaction that repeats all reads and decisions.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Transactional(
        propagation = Propagation.REQUIRED,
        isolation = Isolation.READ_COMMITTED
)
@Retryable(
        predicate = RolledBackTransactionPredicate.class,
        maxRetries = 3,
        delay = 50,
        jitter = 25,
        multiplier = 2,
        maxDelay = 500
)
@interface FinancialOperation {
}
