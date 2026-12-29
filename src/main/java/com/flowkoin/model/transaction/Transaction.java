package com.flowkoin.model.transaction;

import com.flowkoin.exception.InvalidRequestException;
import com.flowkoin.exception.InvalidTransitionException;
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
import java.time.temporal.ChronoUnit;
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
    @Column(nullable = false,length = 10, updatable = false)
    private TransactionType type;

    @Positive
    @Digits(integer = 15, fraction = 4)
    @Column(nullable = false, precision = 19, scale = 4, updatable = false)
    private BigDecimal amount;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(name = "transaction_date",nullable = false, updatable = false)
    private LocalDate transactionDate;

    @Column(name = "created_at",nullable = false, updatable = false)
    private Instant createdAt = stored(Instant.now());

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private TransactionSource source;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 15)
    private TransactionStatus status;

    @Column(name = "occurred_at", updatable = false)
    private Instant occurredAt;

    @ManyToOne(fetch = FetchType.LAZY,optional = false)
    @JoinColumn(name = "user_id",nullable = false, updatable = false)
    private User user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private Category category;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "account_id",nullable = false, updatable = false)
    private Account account;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "destination_account_id", updatable = false)
    private Account destinationAccount;

    // Audit metadata of each state transition.

    @Column(name = "confirmed_at")
    private Instant confirmedAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancellation_reason", length = 500)
    private String cancellationReason;

    @Column(name = "reversed_at")
    private Instant reversedAt;

    @Column(name = "reversal_reason", length = 500)
    private String reversalReason;

    // Set only by migration V5: audit data of this row may be unknown.
    @Column(name = "legacy_audit", nullable = false, insertable = false, updatable = false)
    private boolean legacyAudit;

    @Column(name = "idempotency_key", length = 100, updatable = false)
    private String idempotencyKey;

    @Column(name = "request_fingerprint", length = 64, updatable = false)
    private String requestFingerprint;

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

        if (this.status != TransactionStatus.PENDING
                && this.status != TransactionStatus.CONFIRMED) {
            throw new IllegalArgumentException(
                    "New transactions must be pending or confirmed"
            );
        }

        if (this.status == TransactionStatus.CONFIRMED) {
            this.confirmedAt = this.createdAt;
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
                throw new InvalidRequestException(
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

            requireCompatibleCategory(category);
        }
    }

    private void requireCompatibleCategory(Category category) {

        if (category == null) {
            return;
        }

        if (!sameOwner(user, category.getUser())) {
            throw new IllegalArgumentException(
                    "Category must belong to the same user"
            );
        }

        if (!category.getType().name().equals(type.name())) {
            throw new InvalidRequestException(
                    "Category and transaction types must match"
            );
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
    // ==========================================
    // TRANSACTION STATE TRANSITIONS
    // ==========================================


    public void requireTransitionTo(TransactionStatus target){
        if (!status.canTransitionTo(target)){
            throw new InvalidTransitionException(
                    "Transaction cannot change from " + status + " to " + target
            );
        }
    }

    public void confirm(Instant confirmedAt){
        requireTransitionTo(TransactionStatus.CONFIRMED);

        this.confirmedAt = stored(confirmedAt);
        this.status = TransactionStatus.CONFIRMED;
    }

    public void cancel(Instant cancelledAt, String reason){
        requireTransitionTo(TransactionStatus.CANCELLED);

        this.cancellationReason = transitionReason(reason);
        this.cancelledAt = stored(cancelledAt);
        this.status = TransactionStatus.CANCELLED;
    }

    // Corrects an erroneous record. A real refund is a new INCOME instead.
    public void reverse(Instant reversedAt, String reason){
        requireTransitionTo(TransactionStatus.REVERSED);

        this.reversalReason = transitionReason(reason);
        this.reversedAt = stored(reversedAt);
        this.status = TransactionStatus.REVERSED;
    }

    // PostgreSQL keeps microseconds; without this the stored value would differ.
    private static Instant stored(Instant time){
        return time.truncatedTo(ChronoUnit.MICROS);
    }

    public static String transitionReason(String reason){
        return DomainValidation.requiredText(reason, "Reason", 500);
    }

    // ==========================================
    // CLASSIFICATION
    // ==========================================

    // A null category leaves the transaction unclassified.
    public void changeCategory(Category category) {

        if (type == TransactionType.TRANSFER) {
            throw new InvalidRequestException("Transfers cannot have a category");
        }

        if (status != TransactionStatus.PENDING && status != TransactionStatus.CONFIRMED) {
            throw new InvalidTransitionException(
                    "The category of a " + status + " transaction cannot change"
            );
        }

        requireCompatibleCategory(category);
        this.category = category;
    }

    // ==========================================
    // IDEMPOTENT REGISTRATION
    // ==========================================

    public void identifyRequest(String idempotencyKey, String requestFingerprint){
        if (id != null || this.idempotencyKey != null){
            throw new IllegalStateException(
                    "The request can only be identified once, before persistence"
            );
        }

        this.idempotencyKey = DomainValidation.requiredText(
                idempotencyKey, "Idempotency key", 100
        );
        this.requestFingerprint = DomainValidation.requiredText(
                requestFingerprint, "Request fingerprint", 64
        );
    }
}
