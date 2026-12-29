package com.flowkoin.service;

import com.flowkoin.exception.InactiveAccountException;
import com.flowkoin.exception.InvalidRequestException;
import com.flowkoin.exception.ResourceNotFoundException;
import com.flowkoin.model.account.Account;
import com.flowkoin.model.billing.Bill;
import com.flowkoin.model.billing.BillPayment;
import com.flowkoin.model.common.DomainValidation;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionSource;
import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.model.transaction.TransactionType;
import com.flowkoin.repository.BillPaymentRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class BillPaymentService {

    private final BillPaymentRepository billPaymentRepository;
    private final FinancialLockManager lockManager;
    private final IdempotencyGuard idempotencyGuard;
    private final SpendingPolicy spendingPolicy;

    BillPaymentService(
            BillPaymentRepository billPaymentRepository,
            FinancialLockManager lockManager,
            IdempotencyGuard idempotencyGuard,
            SpendingPolicy spendingPolicy
    ) {
        this.billPaymentRepository = billPaymentRepository;
        this.lockManager = lockManager;
        this.idempotencyGuard = idempotencyGuard;
        this.spendingPolicy = spendingPolicy;
    }

    // ==========================================
    // ATOMIC BILL PAYMENT REGISTRATION
    // ==========================================

    @FinancialOperation
    public RegisteredPayment registerPayment(
            UUID userId,
            UUID billId,
            UUID accountId,
            BigDecimal amount,
            LocalDate paymentDate
    ) {
        return pay(userId, billId, accountId, amount, paymentDate, null);
    }

    // A retry returns the original payment.
    @FinancialOperation
    public RegisteredPayment registerPayment(
            UUID userId,
            UUID billId,
            UUID accountId,
            BigDecimal amount,
            LocalDate paymentDate,
            String idempotencyKey
    ) {
        return pay(userId, billId, accountId, amount, paymentDate, idempotencyKey);
    }

    private RegisteredPayment pay(
            UUID userId,
            UUID billId,
            UUID accountId,
            BigDecimal amount,
            LocalDate paymentDate,
            String idempotencyKey
    ) {

        Objects.requireNonNull(userId, "User is required");
        Objects.requireNonNull(billId, "Bill is required");
        Objects.requireNonNull(accountId, "Account is required");
        Objects.requireNonNull(paymentDate, "Payment date is required");

        BigDecimal paymentAmount = DomainValidation.positiveMoney(amount);

        IdempotentRequest request = IdempotentRequest.of(
                idempotencyKey, "BILL_PAYMENT", billId, accountId,
                paymentAmount.toPlainString(), paymentDate
        );

        lockManager.begin();

        Optional<Transaction> original = idempotencyGuard.findOriginal(userId, request);

        if (original.isPresent()) {
            return new RegisteredPayment(
                    billPaymentRepository
                            .findByTransaction_IdAndUser_Id(original.get().getId(), userId)
                            .orElseThrow(() -> new ResourceNotFoundException("Payment not found")),
                    true);
        }

        Account account = lockManager
                .lockAccounts(userId, List.of(accountId))
                .get(accountId);

        if (!account.isActive()) {
            throw new InactiveAccountException("Account is inactive");
        }

        Bill bill = lockManager.lockBill(userId, billId);

        if (!account.getCurrency().equals(bill.getCurrency())) {
            throw new InvalidRequestException("Account and bill currencies must match");
        }

        spendingPolicy.requirePayable(bill, paymentAmount);
        spendingPolicy.requireFunds(account, paymentAmount, paymentDate);

        Transaction transaction = idempotencyGuard.save(
                Transaction.movement(
                        account,
                        null,
                        TransactionType.EXPENSE,
                        paymentAmount,
                        paymentDate,
                        null,
                        "Bill payment",
                        TransactionSource.MANUAL,
                        TransactionStatus.CONFIRMED
                ),
                request
        );

        return new RegisteredPayment(
                billPaymentRepository.saveAndFlush(new BillPayment(bill, transaction)), false);
    }
}
