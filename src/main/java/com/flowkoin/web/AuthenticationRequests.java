package com.flowkoin.web;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Passwords have no size constraint here because a validation error carries the
 * rejected value, and toString hides them so that they never reach a log.
 */
final class AuthenticationRequests {

    private static final String PASSWORD_RULE = "At least 12 characters and at most 72 bytes in UTF-8";

    private AuthenticationRequests() {}

    @Schema(name = "UserRegistration")
    record Registration(
            @NotBlank @Size(max = 100) String name,
            @NotBlank @Email @Size(max = 254) String email,
            @NotNull @Schema(accessMode = Schema.AccessMode.WRITE_ONLY, description = PASSWORD_RULE) String password,
            @NotBlank String defaultCurrency
    ) {
        @Override
        public String toString() {
            return "Registration[hidden]";
        }
    }

    @Schema(name = "LoginRequest")
    record Login(
            @NotBlank @Size(max = 254) String email,
            @NotNull @Schema(accessMode = Schema.AccessMode.WRITE_ONLY) String password
    ) {
        @Override
        public String toString() {
            return "Login[hidden]";
        }
    }

    @Schema(name = "PasswordChange")
    record PasswordChange(
            @NotNull @Schema(accessMode = Schema.AccessMode.WRITE_ONLY) String currentPassword,
            @NotNull @Schema(accessMode = Schema.AccessMode.WRITE_ONLY, description = PASSWORD_RULE) String newPassword
    ) {
        @Override
        public String toString() {
            return "PasswordChange[hidden]";
        }
    }
}
