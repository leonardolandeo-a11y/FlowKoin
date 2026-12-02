package com.flowkoin.model.account;

import com.flowkoin.model.user.User;
import jakarta.persistence.*;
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

    @ManyToOne(fetch = FetchType.LAZY,optional = false)
    @JoinColumn(name = "user_id",nullable = false)
    private User user;

    @Column(nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AccountType type;

    @Column(length = 100)
    private String institution;

    @Column(nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(name = "opening_balance", nullable = false, precision = 10,scale = 4)
    private BigDecimal openingBalance = BigDecimal.ZERO;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "created_at",nullable = false,updatable = false)
    private Instant createdAt = Instant.now();

    protected Account(){}
    public Account(User user, String name, AccountType type, String institution, String currency, BigDecimal openingBalance) {

        this.user = Objects.requireNonNull(user);
        this.name = Objects.requireNonNull(name).strip();
        this.type = Objects.requireNonNull(type);
        this.institution = institution;

        this.currency = Currency.getInstance(currency).getCurrencyCode();

        this.openingBalance = Objects.requireNonNull(openingBalance);
    }

}
