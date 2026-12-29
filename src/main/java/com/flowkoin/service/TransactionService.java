package com.flowkoin.service;

import com.flowkoin.exception.InactiveAccountException;
import com.flowkoin.exception.InvalidRequestException;
import com.flowkoin.exception.ResourceNotFoundException;
import com.flowkoin.model.account.Account;
import com.flowkoin.model.category.Category;
import com.flowkoin.model.common.DomainValidation;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionSource;
import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.model.transaction.TransactionType;
import com.flowkoin.repository.CategoryRepository;
import com.flowkoin.repository.TransactionRepository;
import org.springframework.data.domain.Page;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class TransactionService {

    private final CategoryRepository categoryRepository;
    private final TransactionRepository transactionRepository;
    private final FinancialLockManager lockManager;
    private final IdempotencyGuard idempotencyGuard;
    private final SpendingPolicy spendingPolicy;

    TransactionService(
            CategoryRepository categoryRepository,
            TransactionRepository transactionRepository,
            FinancialLockManager lockManager,
            IdempotencyGuard idempotencyGuard,
            SpendingPolicy spendingPolicy
    ) {
        this.categoryRepository = categoryRepository;
        this.transactionRepository = transactionRepository;
        this.lockManager = lockManager;
        this.idempotencyGuard = idempotencyGuard;
        this.spendingPolicy = spendingPolicy;
    }

    // ==========================================
    // TRANSACTION QUERIES
    // ==========================================

    public Transaction getTransaction(UUID userId, UUID transactionId) {

        Objects.requireNonNull(userId, "User is required");
        Objects.requireNonNull(transactionId, "Transaction is required");

        return transactionRepository.findByIdAndUser_Id(transactionId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction not found"));
    }

    // The snapshot keeps a page consistent with its total, as in the history of
    // an account.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Transaction> getHistory(
            UUID userId,
            LocalDate startDate,
            LocalDate endDate,
            int page,
            int size
    ) {

        Objects.requireNonNull(userId, "User is required");
        ServiceRequests.requirePeriod(startDate, endDate);

        return transactionRepository
                .findAllByUser_IdAndTransactionDateGreaterThanEqualAndTransactionDateLessThanOrderByTransactionDateDescCreatedAtDescIdAsc(
                        userId, startDate, endDate, ServiceRequests.page(page, size)
                );
    }

    // ==========================================
    // INCOME AND EXPENSE REGISTRATION
    // ==========================================

    // categoryId, description and idempotencyKey are optional.
    @FinancialOperation
    public RegisteredTransaction registerIncome(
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
    public RegisteredTransaction registerExpense(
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

    private RegisteredTransaction registerMovement(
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
            return new RegisteredTransaction(original.get(), true);
        }

        Account account = lockManager
                .lockAccounts(userId, List.of(accountId))
                .get(accountId);

        if (!account.isActive()) {
            throw new InactiveAccountException("Account is inactive");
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

        return new RegisteredTransaction(idempotencyGuard.save(transaction, request), false);
    }

    private Category findActiveCategory(UUID categoryId, UUID userId) {

        if (categoryId == null) {
            return null;
        }

        return categoryRepository.findByIdAndUser_IdAndActiveTrue(categoryId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Category not found"));
    }

    // ==========================================
    // ATOMIC INTERNAL TRANSFER
    // ==========================================

    @FinancialOperation
    public RegisteredTransaction registerTransfer(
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
    public RegisteredTransaction registerTransfer(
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

    private RegisteredTransaction transfer(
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
            throw new InvalidRequestException("Origin and destination must be different");
        }

        IdempotentRequest request = IdempotentRequest.of(
                idempotencyKey, TransactionType.TRANSFER.name(),
                originAccountId, destinationAccountId,
                transferAmount.toPlainString(), transactionDate, description
        );

        lockManager.begin();

        Optional<Transaction> original = idempotencyGuard.findOriginal(userId, request);

        if (original.isPresent()) {
            return new RegisteredTransaction(original.get(), true);
        }

        Map<UUID, Account> accounts = lockManager.lockAccounts(
                userId, List.of(originAccountId, destinationAccountId)
        );

        Account origin = accounts.get(originAccountId);
        Account destination = accounts.get(destinationAccountId);

        if (!origin.isActive() || !destination.isActive()) {
            throw new InactiveAccountException("Both accounts must be active");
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

        return new RegisteredTransaction(idempotencyGuard.save(transaction, request), false);
    }

    // ==========================================
    // CATEGORY CORRECTION
    // ==========================================

    // No account lock: a category is not part of any balance. The version
    // detects a concurrent change of category or status.
    //
    // A null categoryId removes the category. Requesting the current category
    // is a no-op for any expectedVersion.
    @Transactional
    public Transaction changeCategory(
            UUID userId,
            UUID transactionId,
            UUID categoryId,
            Long expectedVersion
    ) {

        Objects.requireNonNull(userId, "User is required");
        Objects.requireNonNull(transactionId, "Transaction is required");
        Objects.requireNonNull(expectedVersion, "Transaction version is required");
        lockManager.limitLockWait();

        Transaction transaction = getTransaction(userId, transactionId);

        Category current = transaction.getCategory();

        if (Objects.equals(current == null ? null : current.getId(), categoryId)) {
            return transaction;
        }

        if (!Objects.equals(transaction.getVersion(), expectedVersion)) {
            throw new ObjectOptimisticLockingFailureException(Transaction.class, transactionId);
        }

        transaction.changeCategory(findActiveCategory(categoryId, userId));

        return transactionRepository.saveAndFlush(transaction);
    }
}
