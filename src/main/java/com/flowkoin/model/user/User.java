package com.flowkoin.model.user;

import jakarta.persistence.*;
import lombok.Getter;

import java.time.Instant;
import java.util.Currency;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "users")
@Getter
public class User {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false,length = 100)
    private String name;

    @Column(nullable = false,unique = true,length = 254)
    private String email;

    @Column(nullable = false,name = "password_hash")
    private String passwordHash;


    @Column(name = "default_currency",nullable = false,length = 3)
    private String defaultCurrency;

    @Column(nullable = false)
    private boolean active = true;

    @Column(nullable = false, name = "created_at", updatable = false)
    private Instant createdAt = Instant.now();
    protected User(){}
    public User(String name, String email, String passwordHash, String defaultCurrency) {

        this.name = Objects.requireNonNull(name).strip();

        this.email = Objects.requireNonNull(email)
                .strip()
                .toLowerCase(Locale.ROOT);

        this.passwordHash = Objects.requireNonNull(passwordHash);

        this.defaultCurrency = Currency.getInstance(defaultCurrency).getCurrencyCode();
    }
}
