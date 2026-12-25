package com.flowkoin.service;

import com.flowkoin.model.account.Account;
import com.flowkoin.model.category.Category;
import com.flowkoin.model.common.DomainValidation;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionSource;
import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.model.transaction.TransactionType;
import com.flowkoin.repository.CategoryRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class TransactionService {

    private final CategoryRepository categoryRepository;
    private final FinancialLockManager lockManager;
    private final IdempotencyGuard idempotencyGuard;
    private final SpendingPolicy spendingPolicy;

    TransactionService(
            CategoryRepository categoryRepository,
            FinancialLockManager lockManager,
            IdempotencyGuard idempotencyGuard,
            SpendingPolicy spendingPolicy
    ) {
        this.categoryRepository = categoryRepository;
        this.lockManager = lockManager;
        this.idempotencyGuard = idempotencyGuard;
        this.spendingPolicy = spendingPolicy;
    }

    // ==========================================
    // INCOME AND EXPENSE REGISTRATION
    // ==========================================

    // categoryId, description and idempotencyKey are optional.
    @FinancialOperation
    public UUID registerIncome(
            UUID userId,
            UUID accountId,
            UUID categoryId,
            BigDecimal amount,
            LocalDate transactionDate,
            String description,
            TransactionStatus status,
            String idempotencyKey
    ) {
        return registerMovement(
                TransactionType.INCOME, userId, accountId, categoryId, amount,
                transactionDate, description, status, idempotencyKey
        );
    }

    @FinancialOperation
    public UUID registerExpense(
            UUID userId,
            UUID accountId,
            UUID categoryId,
            BigDecimal amount,
            LocalDate transactionDate,
            String description,
            TransactionStatus status,
            String idempotencyKey
    ) {
        return registerMovement(
                TransactionType.EXPENSE, userId, accountId, categoryId, amount,
                transactionDate, description, status, idempotencyKey
        );
    }

    private UUID registerMovement(
            TransactionType type,
            UUID userId,
            UUID accountId,
            UUID categoryId,
            BigDecimal amount,
            LocalDate transactionDate,
            String description,
            TransactionStatus status,
            String idempotencyKey
    ) {

        Objects.requireNonNull(userId, "User is required");
        Objects.requireNonNull(accountId, "Account is required");
        Objects.requireNonNull(transactionDate, "Transaction date is required");
        Objects.requireNonNull(status, "Status is required");

        BigDecimal movementAmount = DomainValidation.positiveMoney(amount);

        IdempotentRequest request = IdempotentRequest.of(
                idempotencyKey, type.name(), accountId, categoryId,
                movementAmount.toPlainString(), transactionDate, description, status
        );

        lockManager.begin();

        Optional<Transaction> original = idempotencyGuard.findOriginal(userId, request);

        if (original.isPresent()) {
            return original.get().getId();
        }

        Account account = lockManager
                .lockAccounts(userId, List.of(accountId))
                .get(accountId);

        if (!account.isActive()) {
            throw new IllegalStateException("Account is inactive");
        }

        Transaction transaction = Transaction.movement(
                account,
                findActiveCategory(categoryId, userId),
                type,
                movementAmount,
                transactionDate,
                null,
                description,
                TransactionSource.MANUAL,
                status
        );

        // Pending expenses reserve nothing: funds are checked on confirmation.
        if (type == TransactionType.EXPENSE && status == TransactionStatus.CONFIRMED) {
            spendingPolicy.requireFunds(account, movementAmount, transactionDate);
        }

        return idempotencyGuard.save(transaction, request).getId();
    }

    private Category findActiveCategory(UUID categoryId, UUID userId) {

        if (categoryId == null) {
            return null;
        }

        return categoryRepository.findByIdAndUser_IdAndActiveTrue(categoryId, userId)
                .orElseThrow(() -> new NoSuchElementException("Category not found"));
    }

    // ==========================================
    // ATOMIC INTERNAL TRANSFER
    // ==========================================

    @FinancialOperation
    public UUID registerTransfer(
            UUID userId,
            UUID originAccountId,
            UUID destinationAccountId,
            BigDecimal amount,
            LocalDate transactionDate,
            String description
    ) {
        return transfer(
                userId, originAccountId, destinationAccountId,
                amount, transactionDate, description, null
        );
    }

    @FinancialOperation
    public UUID registerTransfer(
            UUID userId,
            UUID originAccountId,
            UUID destinationAccountId,
            BigDecimal amount,
            LocalDate transactionDate,
            String description,
            String idempotencyKey
    ) {
        return transfer(
                userId, originAccountId, destinationAccountId,
                amount, transactionDate, description, idempotencyKey
        );
    }

    private UUID transfer(
            UUID userId,
            UUID originAccountId,
            UUID destinationAccountId,
            BigDecimal amount,
            LocalDate transactionDate,
            String description,
            String idempotencyKey
    ) {

        Objects.requireNonNull(userId, "User is required");
        Objects.requireNonNull(originAccountId, "Origin account is required");
        Objects.requireNonNull(destinationAccountId, "Destination account is required");
        Objects.requireNonNull(transactionDate, "Transaction date is required");

        BigDecimal transferAmount = DomainValidation.positiveMoney(amount);

        if (originAccountId.equals(destinationAccountId)) {
            throw new IllegalArgumentException("Origin and destination must be different");
        }

        IdempotentRequest request = IdempotentRequest.of(
                idempotencyKey, TransactionType.TRANSFER.name(),
                originAccountId, destinationAccountId,
                transferAmount.toPlainString(), transactionDate, description
        );

        lockManager.begin();

        Optional<Transaction> original = idempotencyGuard.findOriginal(userId, request);

        if (original.isPresent()) {
            return original.get().getId();
        }

        Map<UUID, Account> accounts = lockManager.lockAccounts(
                userId, List.of(originAccountId, destinationAccountId)
        );

        Account origin = accounts.get(originAccountId);
        Account destination = accounts.get(destinationAccountId);

        if (!origin.isActive() || !destination.isActive()) {
            throw new IllegalStateException("Both accounts must be active");
        }

        // The factory validates ownership and currency.
        Transaction transaction = Transaction.transfer(
                origin,
                destination,
                transferAmount,
                transactionDate,
                null,
                description,
                TransactionSource.MANUAL,
                TransactionStatus.CONFIRMED
        );

        spendingPolicy.requireFunds(origin, transferAmount, transactionDate);

        return idempotencyGuard.save(transaction, request).getId();
    }
}
