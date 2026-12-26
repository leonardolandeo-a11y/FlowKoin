package com.flowkoin.web;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Passwords have no size constraint here because a validation error carries the
 * rejected value, and toString hides them so that they never reach a log.
 */
final class AuthenticationRequests {

    private AuthenticationRequests() {}

    record Registration(
            @NotBlank @Size(max = 100) String name,
            @NotBlank @Email @Size(max = 254) String email,
            @NotNull String password,
            @NotBlank String defaultCurrency
    ) {
        @Override
        public String toString() {
            return "Registration[hidden]";
        }
    }

    record Login(
            @NotBlank @Size(max = 254) String email,
            @NotNull String password
    ) {
        @Override
        public String toString() {
            return "Login[hidden]";
        }
    }

    record PasswordChange(
            @NotNull String currentPassword,
            @NotNull String newPassword
    ) {
        @Override
        public String toString() {
            return "PasswordChange[hidden]";
        }
    }
}
