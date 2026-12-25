package com.flowkoin.service;

import com.flowkoin.exception.IdempotencyConflictException;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.repository.TransactionRepository;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.UUID;

@Component
class IdempotencyGuard {

    private final FinancialLockManager lockManager;
    private final TransactionRepository transactionRepository;

    IdempotencyGuard(
            FinancialLockManager lockManager,
            TransactionRepository transactionRepository
    ) {
        this.lockManager = lockManager;
        this.transactionRepository = transactionRepository;
    }

    // Call before validating account state, funds or outstanding amounts:
    // they may have changed since the original request succeeded.
    Optional<Transaction> findOriginal(UUID userId, IdempotentRequest request) {

        if (!request.isIdentified()) {
            return Optional.empty();
        }

        lockManager.lockIdempotencyKey(userId, request.key());

        Optional<Transaction> original = transactionRepository
                .findByUser_IdAndIdempotencyKey(userId, request.key());

        if (original.isPresent()
                && !original.get().getRequestFingerprint().equals(request.fingerprint())) {
            throw new IdempotencyConflictException();
        }

        return original;
    }

    // Stores the key in the same row as the financial movement.
    Transaction save(Transaction transaction, IdempotentRequest request) {

        if (request.isIdentified()) {
            transaction.identifyRequest(request.key(), request.fingerprint());
        }

        return transactionRepository.saveAndFlush(transaction);
    }
}
