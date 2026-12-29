package com.flowkoin.model.billing;

import com.flowkoin.exception.CancelledBillException;
import com.flowkoin.model.common.DomainValidation;
import com.flowkoin.model.user.User;
import jakarta.persistence.*;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.Getter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Currency;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "bills")
@Getter
public class Bill {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Version
    @Column(nullable = false)
    private Long version;

    @NotBlank
    @Size(max = 100)
    @Column(nullable = false,length = 100)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Positive
    @Digits(integer = 15,fraction = 4)
    @Column(name = "total_amount",nullable = false,precision = 19,scale = 4)
    private BigDecimal totalAmount;

    @Column(nullable = false,length = 3, updatable = false)
    private String currency;

    @Column(name = "due_date")
    private LocalDate dueDate;

    @Column(name = "created_at",nullable = false,updatable = false)
    private Instant createdAt;


    @ManyToOne(fetch = FetchType.LAZY,optional = false)
    @JoinColumn(name = "user_id",nullable = false, updatable = false)
    private User user;
    // Both are null while the bill is active.

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancellation_reason", length = 500)
    private String cancellationReason;

    protected Bill() {
    }
    public Bill(
            User user,
            String name,
            String description,
            BigDecimal totalAmount,
            String currency,
            LocalDate dueDate,
            Instant createdAt
    ) {

        this.user = Objects.requireNonNull(user);

        this.name = DomainValidation.requiredText(
                name, "Bill name", 100
        );

        this.description = description;

        this.totalAmount =
                DomainValidation.positiveMoney(totalAmount);

        this.currency =
                DomainValidation.currency(currency);

        this.dueDate = dueDate;
        this.createdAt = DomainValidation.timestamp(createdAt);
    }

    // Replaces all three values; description and dueDate are optional.
    public void updateDetails(String name, String description, LocalDate dueDate) {
        requireActive();

        this.name = DomainValidation.requiredText(name, "Bill name", 100);
        this.description = description;
        this.dueDate = dueDate;
    }

    public void changeTotalAmount(BigDecimal totalAmount) {
        requireActive();

        this.totalAmount = DomainValidation.positiveMoney(totalAmount);
    }

    public boolean isCancelled() {
        return cancelledAt != null;
    }

    public void requireActive() {
        if (isCancelled()) {
            throw new CancelledBillException();
        }
    }

    public void cancel(Instant cancelledAt, String reason) {
        requireActive();

        this.cancellationReason = normalizeReason(reason);
        this.cancelledAt = DomainValidation.timestamp(cancelledAt);
    }

    public static String normalizeReason(String reason) {
        return DomainValidation.requiredText(reason, "Reason", 500);
    }
}
