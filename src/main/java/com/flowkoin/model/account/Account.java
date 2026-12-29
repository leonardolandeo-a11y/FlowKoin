package com.flowkoin.model.account;

import com.flowkoin.exception.InvalidRequestException;
import com.flowkoin.model.common.DomainValidation;
import com.flowkoin.model.user.User;
import jakarta.persistence.*;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "accounts")
@Getter
public class Account {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Version
    @Column(nullable = false)
    private Long version;

    @ManyToOne(fetch = FetchType.LAZY,optional = false)
    @JoinColumn(name = "user_id",nullable = false, updatable = false)
    private User user;

    @NotBlank
    @Size(max = 100)
    @Column(nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private AccountType type;

    @Size(max = 100)
    @Column(length = 100)
    private String institution;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Digits(integer = 15, fraction = 4)
    @Column(name = "opening_balance", nullable = false, precision = 19,scale = 4, updatable = false)
    private BigDecimal openingBalance = BigDecimal.ZERO;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    // PostgreSQL keeps microseconds; without this the stored value would differ.
    @Column(name = "created_at",nullable = false,updatable = false)
    private Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);

    protected Account(){}
    public Account(
            User user,
            String name,
            AccountType type,
            String institution,
            String currency,
            BigDecimal openingBalance
    ) {

        this.user = Objects.requireNonNull(user);

        this.name = DomainValidation.requiredText(
                name, "Account name", 100
        );

        this.type = Objects.requireNonNull(type);

        this.institution = institution == null ? null : DomainValidation.requiredText(institution, "Institution", 100);

        this.currency = DomainValidation.currency(currency);

        this.openingBalance = DomainValidation.money(openingBalance);

        if (this.openingBalance.signum() < 0 && !type.isOverdraftAllowed()) {
            throw new InvalidRequestException(
                    "Opening balance cannot be negative for this account type"
            );
        }
    }

    public void rename(String name) {

        this.name = DomainValidation.requiredText(
                name,
                "Account name",
                100
        );
    }

    // Replaces both values; a null institution clears it.
    public void updateDetails(String name, String institution) {

        String newName = DomainValidation.requiredText(
                name, "Account name", 100
        );

        this.institution = institution == null
                ? null
                : DomainValidation.requiredText(institution, "Institution", 100);
        this.name = newName;
    }

    public void deactivate() {
        this.active = false;
    }

    public void reactivate() {
        this.active = true;
    }
}
