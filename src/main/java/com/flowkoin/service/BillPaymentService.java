package com.flowkoin.service;

import com.flowkoin.exception.BillOverpaymentException;
import com.flowkoin.model.account.Account;
import com.flowkoin.model.billing.Bill;
import com.flowkoin.model.billing.BillPayment;
import com.flowkoin.model.common.DomainValidation;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionSource;
import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.model.transaction.TransactionType;
import com.flowkoin.repository.AccountRepository;
import com.flowkoin.repository.BillPaymentRepository;
import com.flowkoin.repository.BillRepository;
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
public class BillPaymentService {
    private final AccountRepository accountRepository;
    private final BillRepository billRepository;
    private final BillPaymentRepository billPaymentRepository;
    private final TransactionRepository transactionRepository;

    public BillPaymentService(
            AccountRepository accountRepository,
            BillRepository billRepository,
            BillPaymentRepository billPaymentRepository,
            TransactionRepository transactionRepository
    ) {

        this.accountRepository = accountRepository;
        this.billRepository = billRepository;
        this.billPaymentRepository = billPaymentRepository;
        this.transactionRepository = transactionRepository;
    }

    // ==========================================
    // TRANSACTION COMPATIBILITY
    // ==========================================

    private void requireCompatibleTransaction(){
        Integer isolation = TransactionSynchronizationManager.getCurrentTransactionIsolationLevel();
        if (
                !Integer.valueOf(Connection.TRANSACTION_READ_COMMITTED).equals(isolation)
                || TransactionSynchronizationManager.isCurrentTransactionReadOnly()
        ){
            throw  new IllegalStateException(
                    "Bill payment requires a writable" + "READ_COMMITED transaction"
            );
        }
    }


    // ==========================================
    // ATOMIC BILL PAYMENT REGISTRATION
    // ==========================================
    @Transactional(
            propagation = Propagation.REQUIRED,
            isolation = Isolation.READ_COMMITTED
    )
    public UUID registerPayment(
            UUID userId,
            UUID billId,
            UUID accountId,
            BigDecimal amount,
            LocalDate paymentDate
    ) {
        requireCompatibleTransaction();
        Objects.requireNonNull(userId, "User is required");
        Objects.requireNonNull(billId, "Bill is required");
        Objects.requireNonNull(accountId, "Account is required");

        Objects.requireNonNull(
                paymentDate,
                "Payment date is required"
        );

        BigDecimal paymentAmount= DomainValidation.positiveMoney(amount);

        // ======================================
        // 1. LOCK ACCOUNT
        // ======================================
        Account account = accountRepository.findByIdForUpdate(accountId, userId)
                .orElseThrow(()-> new NoSuchElementException("Account not found"));
        if (!account.isActive()){
            throw new IllegalStateException("Account is inactive");
        }
        // ======================================
        // 2. LOCK BILL
        // ======================================
        Bill bill = billRepository.findByIdForUpdate(billId,userId)
                .orElseThrow(()-> new NoSuchElementException("Bill not found"));

        // ======================================
        // 3. VALIDATE CURRENCY
        // ======================================
        if (!account.getCurrency().equals(bill.getCurrency())){
            throw new IllegalArgumentException("Account and bill currencies must match");
        }

        // ======================================
        // 4. CALCULATE CONFIRMED PAYMENTS
        // ======================================

        BigDecimal paidAmount = billPaymentRepository.findTotalConfirmedPaidAmount(userId,billId)
                .orElseThrow(()->new NoSuchElementException("Bill not found"));
        BigDecimal remainingAmount = bill.getTotalAmount().subtract(paidAmount);

        // ======================================
        // 5. PREVENT OVERPAYMENT
        // ======================================
        if (paymentAmount.compareTo(remainingAmount)>0){
            throw new BillOverpaymentException(
                    paymentAmount,
                    remainingAmount
            );
        }
        // ======================================
        // 6. CREATE EXPENSE TRANSACTION
        // ======================================
        Transaction transaction = Transaction.movement(
                account,
                null,
                TransactionType.EXPENSE,
                paymentAmount,
                paymentDate,
                null,
                "Bill payment",
                TransactionSource.MANUAL,
                TransactionStatus.CONFIRMED
        );
        transaction = transactionRepository.saveAndFlush(transaction);

        // ======================================
        // 7. CREATE PAYMENT ASSOCIATION
        // ======================================
        BillPayment payment = new BillPayment(
                bill,
                transaction
        );
        return billPaymentRepository.saveAndFlush(payment).getId();
    }
}
