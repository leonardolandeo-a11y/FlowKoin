package com.flowkoin.service;

import com.flowkoin.exception.ResourceNotFoundException;
import com.flowkoin.model.account.Account;
import com.flowkoin.model.billing.Bill;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.repository.AccountRepository;
import com.flowkoin.repository.BillRepository;
import com.flowkoin.repository.TransactionRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Connection;
import java.time.Duration;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;
import java.util.UUID;

/**
 * Locking protocol of every balance-affecting operation. Call the methods in
 * this order: begin, lockIdempotencyKey, lockAccounts, lockBill, lockTransaction.
 */
@Component
class FinancialLockManager {

    private final AccountRepository accountRepository;
    private final BillRepository billRepository;
    private final TransactionRepository transactionRepository;
    private final JdbcTemplate jdbcTemplate;
    private final Duration lockTimeout;

    FinancialLockManager(
            AccountRepository accountRepository,
            BillRepository billRepository,
            TransactionRepository transactionRepository,
            JdbcTemplate jdbcTemplate,
            @Value("${flowkoin.financial.lock-timeout}") Duration lockTimeout
    ) {
        // PostgreSQL reads zero as "wait forever".
        if (lockTimeout.toMillis() <= 0) {
            throw new IllegalArgumentException("Lock timeout must be positive");
        }

        this.accountRepository = accountRepository;
        this.billRepository = billRepository;
        this.transactionRepository = transactionRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.lockTimeout = lockTimeout;
    }

    // READ_COMMITTED lets a query that follows a lock wait see
    // what the previous lock holder committed.
    void begin() {

        Integer isolation = TransactionSynchronizationManager
                .getCurrentTransactionIsolationLevel();

        if (!Integer.valueOf(Connection.TRANSACTION_READ_COMMITTED).equals(isolation)
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
            throw new IllegalStateException(
                    "Financial operations require a writable "
                            + "READ_COMMITTED transaction"
            );
        }

        limitLockWait();
    }

    // Also covers the row lock taken by a plain UPDATE, so an optimistic edit
    // needs only this call and no lock of its own.
    void limitLockWait() {

        // Same effect as SET LOCAL: ends with the transaction.
        jdbcTemplate.queryForObject(
                "SELECT set_config('lock_timeout', ?, TRUE)",
                String.class,
                lockTimeout.toMillis() + "ms"
        );
    }

    // Serializes requests that share a key, even on different accounts.
    // A hash collision only makes unrelated requests wait.
    void lockIdempotencyKey(UUID userId, String key) {

        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))",
                (RowCallbackHandler) row -> { },
                userId + ":" + key
        );
    }

    Map<UUID, Account> lockAccounts(UUID userId, Collection<UUID> accountIds) {

        Map<UUID, Account> accounts = new LinkedHashMap<>();

        for (UUID accountId : new TreeSet<>(accountIds)) {
            accounts.put(
                    accountId,
                    accountRepository.findByIdForUpdate(accountId, userId)
                            .orElseThrow(() -> new ResourceNotFoundException("Account not found"))
            );
        }

        return accounts;
    }

    Bill lockBill(UUID userId, UUID billId) {
        return billRepository.findByIdForUpdate(billId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Bill not found"));
    }

    Transaction lockTransaction(UUID userId, UUID transactionId) {
        return transactionRepository.findByIdForUpdate(transactionId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction not found"));
    }
}
