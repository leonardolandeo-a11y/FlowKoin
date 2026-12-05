package com.flowkoin.model.transaction;

import com.flowkoin.model.account.Account;
import com.flowkoin.model.category.Category;
import com.flowkoin.model.user.User;
import jakarta.persistence.*;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Positive;
import lombok.Getter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

import com.flowkoin.model.common.DomainValidation;
@Entity
@Table(name = "transactions",
    indexes = {
        @Index(
                name = "idx_transaction_user_date",
                columnList = "user_id, transaction_date"
        ),
        @Index(
                name = "idx_transaction_account_date",
                columnList = "account_id, transaction_date"
        ),
        @Index(
                name = "idx_transaction_destination_date",
                columnList = "destination_account_id, transaction_date"
        )
    }
)
@Getter
public class Transaction {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Version
    @Column(nullable = false)
    private Long version;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false,length = 10)
    private TransactionType type;

    @Positive
    @Digits(integer = 15, fraction = 4)
    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "transaction_date",nullable = false)
    private LocalDate transactionDate;

    @Column(name = "created_at",nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransactionSource source;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 15)
    private TransactionStatus status;

    @Column(name = "occurred_at")
    private Instant occurredAt;

    @ManyToOne(fetch = FetchType.LAZY,optional = false)
    @JoinColumn(name = "user_id",nullable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private Category category;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id",nullable = false)
    private Account account;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "destination_account_id")
    private Account destinationAccount;

    protected Transaction(){}

    private Transaction(
            Account account,
            Account destinationAccount,
            Category category,
            TransactionType type,
            BigDecimal amount,
            LocalDate transactionDate,
            Instant occurredAt,
            String description,
            TransactionSource source,
            TransactionStatus status
    ) {

        this.account = Objects.requireNonNull(account);
        this.user = account.getUser();
        this.destinationAccount = destinationAccount;
        this.category = category;
        this.type = Objects.requireNonNull(type);

        this.amount = DomainValidation.positiveMoney(amount);

        this.currency = account.getCurrency();
        this.transactionDate = Objects.requireNonNull(transactionDate);
        this.occurredAt = occurredAt;
        this.description = description;
        this.source = Objects.requireNonNull(source);
        this.status = Objects.requireNonNull(status);

        if (this.status == TransactionStatus.REVERSED) {
            throw new IllegalArgumentException(
                    "New transactions cannot be reversed"
            );
        }

        validate();
    }

    private void validate(){
        if (amount.signum() <= 0 || amount.precision() > 19) {
            throw new IllegalArgumentException(
                    "Invalid transaction amount"
            );
        }
        if (type == TransactionType.TRANSFER) {

            if (destinationAccount == null) {
                throw new IllegalArgumentException(
                        "Destination account is required"
                );
            }

            if (account == destinationAccount || (account.getId() != null && account.getId().equals(destinationAccount.getId()))) {

                throw new IllegalArgumentException(
                        "Accounts must be different"
                );
            }

            if (!sameOwner(user, destinationAccount.getUser())) {
                throw new IllegalArgumentException(
                        "Accounts must belong to the same user"
                );
            }

            if (!currency.equals(destinationAccount.getCurrency())) {
                throw new IllegalArgumentException(
                        "Cross-currency transfers are not supported"
                );
            }

            if (category != null) {
                throw new IllegalArgumentException(
                        "Transfers cannot have a category"
                );
            }

        } else {

            if (destinationAccount != null) {
                throw new IllegalArgumentException(
                        "Only transfers have a destination account"
                );
            }

            if (category != null) {

                if (!sameOwner(user, category.getUser())) {
                    throw new IllegalArgumentException(
                            "Category must belong to the same user"
                    );
                }

                if (!category.getType().name().equals(type.name())) {
                    throw new IllegalArgumentException(
                            "Category and transaction types must match"
                    );
                }
            }
        }
    }
    public static boolean sameOwner(User first, User second){
        return first != null &&
                second != null &&
                (first == second || (first.getId() != null && first.getId().equals(second.getId())));
    }

    public static Transaction transfer(
            Account origin,
            Account destination,
            BigDecimal amount,
            LocalDate transactionDate,
            Instant occurredAt,
            String description,
            TransactionSource source,
            TransactionStatus status
    ){
        return new Transaction(
                origin,
                Objects.requireNonNull(destination),
                null,
                TransactionType.TRANSFER,
                amount,
                transactionDate,
                occurredAt,
                description,
                source,
                status
        );
    }
    public static Transaction movement(
            Account account,
            Category category,
            TransactionType type,
            BigDecimal amount,
            LocalDate transactionDate,
            Instant occurredAt,
            String description,
            TransactionSource source,
            TransactionStatus status
    ){
        if (type == TransactionType.TRANSFER) {
            throw new IllegalArgumentException(
                    "Use transfer() for internal transfers"
            );
        }

        return new Transaction(
                account,
                null,
                category,
                type,
                amount,
                transactionDate,
                occurredAt,
                description,
                source,
                status
        );
    }




}
