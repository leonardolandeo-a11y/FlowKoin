package com.flowkoin.model.account;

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
    @JoinColumn(name = "user_id",nullable = false)
    private User user;

    @NotBlank
    @Size(max = 100)
    @Column(nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AccountType type;

    @Size(max = 100)
    @Column(length = 100)
    private String institution;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Digits(integer = 15, fraction = 4)
    @Column(name = "opening_balance", nullable = false, precision = 19,scale = 4)
    private BigDecimal openingBalance = BigDecimal.ZERO;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at",nullable = false,updatable = false)
    private Instant createdAt = Instant.now();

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
    }

    public void rename(String name) {

        this.name = DomainValidation.requiredText(
                name,
                "Account name",
                100
        );
    }
}
