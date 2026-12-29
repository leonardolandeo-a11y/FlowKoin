package com.flowkoin.service;

import com.flowkoin.exception.BillOverpaymentException;
import com.flowkoin.exception.InsufficientFundsException;
import com.flowkoin.exception.ResourceNotFoundException;
import com.flowkoin.model.account.Account;
import com.flowkoin.model.billing.Bill;
import com.flowkoin.repository.BillPaymentRepository;
import com.flowkoin.repository.TransactionRepository;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Validates new spending only. Corrections may still leave a negative balance,
 * so a non-negative balance is not an invariant.
 */
@Component
class SpendingPolicy {

    private final BillPaymentRepository billPaymentRepository;
    private final TransactionRepository transactionRepository;

    SpendingPolicy(
            BillPaymentRepository billPaymentRepository,
            TransactionRepository transactionRepository
    ) {
        this.billPaymentRepository = billPaymentRepository;
        this.transactionRepository = transactionRepository;
    }

    // The account must already be locked.
    void requireFunds(Account account, BigDecimal amount, LocalDate transactionDate) {

        if (account.getType().isOverdraftAllowed()) {
            return;
        }

        BigDecimal available = transactionRepository
                .findLowestConfirmedBalanceFrom(
                        account.getUser().getId(),
                        account.getId(),
                        transactionDate
                )
                .orElseThrow(() -> new ResourceNotFoundException("Account not found"));

        if (amount.compareTo(available) > 0) {
            throw new InsufficientFundsException(amount, available);
        }
    }

    // The bill must already be locked. Counts confirmed payments of any date.
    void requirePayable(Bill bill, BigDecimal amount) {

        bill.requireActive();

        BigDecimal paidAmount = billPaymentRepository
                .findTotalConfirmedPaidAmount(bill.getUser().getId(), bill.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Bill not found"));

        BigDecimal remainingAmount = bill.getTotalAmount().subtract(paidAmount);

        if (amount.compareTo(remainingAmount) > 0) {
            throw new BillOverpaymentException(amount, remainingAmount);
        }
    }
}
