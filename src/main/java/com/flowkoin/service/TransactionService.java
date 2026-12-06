package com.flowkoin.service;

import com.flowkoin.model.account.Account;
import com.flowkoin.model.common.DomainValidation;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionSource;
import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.repository.AccountRepository;
import com.flowkoin.repository.TransactionRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;

@Service
public class TransactionService {
    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;

    public TransactionService(
            AccountRepository accountRepository,
            TransactionRepository transactionRepository
    ) {

        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
    }

    // ==========================================
    // TRANSACTION COMPATIBILITY
    // ==========================================

    private void requireCompatibleTransaction() {

        Integer isolation = TransactionSynchronizationManager.getCurrentTransactionIsolationLevel();

        if (!Integer.valueOf(Connection.TRANSACTION_READ_COMMITTED).equals(isolation)
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {

            throw new IllegalStateException(
                    "Transfer requires a writable "
                            + "READ_COMMITTED transaction"
            );
        }
    }
    // ==========================================
    // OWNERSHIP-AWARE ACCOUNT LOCKING
    // ==========================================

    private Account lockAccount(
            UUID accountId,
            UUID userId
    ){
        return accountRepository.findByIdForUpdate(accountId,userId)
                .orElseThrow(()-> new NoSuchElementException("Account not found"));
    }
    // ==========================================
    // ATOMIC INTERNAL TRANSFER
    // ==========================================

    @Transactional(
            propagation = Propagation.REQUIRED,
            isolation = Isolation.READ_COMMITTED
    )
    public UUID registerTransfer(
        UUID userId,
        UUID originAccountId,
        UUID destinationAccountId,
        BigDecimal amount,
        LocalDate transactionDate,
        String description
    ){
        requireCompatibleTransaction();
        Objects.requireNonNull(
                userId,
                "User is required"
        );

        Objects.requireNonNull(
                originAccountId,
                "Origin account is required"
        );

        Objects.requireNonNull(
                destinationAccountId,
                "Destination account is required"
        );

        Objects.requireNonNull(
                transactionDate,
                "Transaction date is required"
        );

        BigDecimal transferAmount = DomainValidation.positiveMoney(amount);
        // ======================================
        // 1. PREVENT SELF-TRANSFERS
        // ======================================
        if (originAccountId.equals(destinationAccountId)){
            throw new IllegalArgumentException("Origin and destination must be different");
        }

        // ======================================
        // 2. DETERMINE GLOBAL LOCK ORDER
        // ======================================

        boolean originFirst = originAccountId.compareTo(destinationAccountId) < 0;


        UUID firstAccountId = originFirst ? originAccountId: destinationAccountId;
        UUID secondAccountId = originFirst ? destinationAccountId: originAccountId;

        // ======================================
        // 3. ACQUIRE ACCOUNT LOCKS
        // ======================================
        Account firstAccount = lockAccount(firstAccountId, userId);
        Account secondAccount = lockAccount(secondAccountId,userId);
        // ======================================
        // 4. RESTORE FINANCIAL DIRECTION
        // ======================================

        Account origin = originFirst ? firstAccount: secondAccount;
        Account destination = originFirst ? secondAccount : firstAccount;
        // ======================================
        // 5. VALIDATE ACCOUNT STATUS
        // ======================================
        if(!origin.isActive() || !destination.isActive()){
            throw new IllegalStateException("Both accounts must be active");
        }
        // ======================================
        // 6. VALIDATE CURRENCY
        // ======================================
        if (!origin.getCurrency().equals(destination.getCurrency())){
            throw new IllegalArgumentException("Cross-currency transfers are not supported");
        }
        // ======================================
        // 7. CREATE TRANSFER
        // ======================================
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
        // ======================================
        // 8. PERSIST TRANSFER
        // ======================================
        return transactionRepository.saveAndFlush(transaction).getId();
    }

}
