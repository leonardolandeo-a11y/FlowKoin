package com.flowkoin.model.user;

import com.flowkoin.model.common.DomainValidation;
import jakarta.persistence.*;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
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

    @Version
    @Column(nullable = false)
    private Long version;

    @NotBlank
    @Size(max = 100)
    @Column(nullable = false,length = 100)
    private String name;

    @NotBlank
    @Email
    @Size(max = 254)
    @Column(nullable = false,unique = true,length = 254)
    private String email;


    @NotBlank
    @Size(max = 255)
    @Column(nullable = false,name = "password_hash",length = 255)
    private String passwordHash;


    // Sessions remember this value; raising it closes them.
    @Column(nullable = false, name = "credential_version")
    private long credentialVersion = 1;

    @Column(name = "default_currency",nullable = false,length = 3)
    private String defaultCurrency;

    @Column(nullable = false)
    private boolean active = true;

    @Column(nullable = false, name = "created_at", updatable = false)
    private Instant createdAt = Instant.now();

    protected User(){}

    public User(
            String name,
            String email,
            String passwordHash,
            String defaultCurrency
    ) {

        this.name = DomainValidation.requiredText(
                name, "Name", 100
        );

        this.email = normalizeEmail(email);

        this.passwordHash = DomainValidation.requiredText(
                passwordHash, "Password hash", 255
        );

        this.defaultCurrency =
                DomainValidation.currency(defaultCurrency);
    }

    public static String normalizeEmail(String email) {
        return DomainValidation.requiredText(
                email, "Email", 254
        ).toLowerCase(Locale.ROOT);
    }

    // Expects an already hashed password.
    public void changePasswordHash(String passwordHash) {
        this.passwordHash = DomainValidation.requiredText(
                passwordHash, "Password hash", 255
        );
        this.credentialVersion++;
    }
}
