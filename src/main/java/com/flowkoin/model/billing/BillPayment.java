package com.flowkoin.model.billing;

import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.model.transaction.TransactionType;
import com.flowkoin.model.user.User;
import jakarta.persistence.*;
import lombok.Getter;

import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "bill_payments")
@Getter
public class BillPayment {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @ManyToOne(fetch = FetchType.LAZY,optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY,optional = false)
    @JoinColumn(name = "bill_id",nullable = false, updatable = false)
    private Bill bill;

    @OneToOne(fetch = FetchType.LAZY,optional = false)
    @JoinColumn(name = "transaction_id",nullable = false,unique = true, updatable = false)
    private Transaction transaction;
    protected BillPayment() {
    }
    public BillPayment(Bill bill, Transaction transaction) {

        this.bill = Objects.requireNonNull(bill);
        this.transaction = Objects.requireNonNull(transaction);
        this.user = bill.getUser();
        this.currency = bill.getCurrency();

        validate();
    }

    private void validate() {

        if (!Transaction.sameOwner(bill.getUser(), transaction.getUser())) {

            throw new IllegalArgumentException(
                    "Bill and transaction must belong to the same user"
            );
        }

        if (transaction.getType() != TransactionType.EXPENSE) {
            throw new IllegalArgumentException(
                    "Bill payments must be expense transactions"
            );
        }

        if (transaction.getStatus() != TransactionStatus.CONFIRMED) {
            throw new IllegalArgumentException(
                    "Transaction must be confirmed"
            );
        }

        if (!bill.getCurrency().equals(transaction.getCurrency())) {
            throw new IllegalArgumentException(
                    "Bill and transaction currencies must match"
            );
        }
        if (transaction.getAmount().compareTo(bill.getTotalAmount()) > 0) {

            throw new IllegalArgumentException(
                    "Payment exceeds total bill amount"
            );
        }
    }

}
