package com.flowkoin.service;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

import java.time.Duration;

/**
 * Security limits. The values live in application.yaml; a missing or unsafe one
 * stops the application at startup.
 */
@Validated
@ConfigurationProperties("flowkoin.security")
public record SecurityProperties(
        boolean registrationEnabled,
        @Min(4) @Max(16) int passwordStrength,
        @NotNull @DurationMin(minutes = 1) Duration sessionMaxLifetime,
        @NotNull DataSize maxRequestBody,
        @NotNull @DurationMin(millis = 100) Duration attemptCleanupInterval,
        @NotNull @Valid Login login,
        @NotNull @Valid Registration registration,
        @NotNull @Valid Hashing hashing
) {

    public record Login(
            @Min(1) int maxPerEmailAndIp,
            @Min(1) int maxPerIp,
            @NotNull @DurationMin(minutes = 1) Duration window
    ) {
        @AssertTrue(message = "max-per-email-and-ip must not exceed max-per-ip")
        public boolean isEmailLimitWithinAddressLimit() {
            return maxPerEmailAndIp <= maxPerIp;
        }
    }

    public record Registration(
            @Min(1) int maxPerIp,
            @NotNull @DurationMin(minutes = 1) Duration window
    ) {}

    /** How many password hashes run at once, and how long a request waits for a turn. */
    public record Hashing(
            @Min(1) int maxConcurrent,
            @NotNull @DurationMin(millis = 0) Duration maxWait
    ) {}

    // Chunked bodies of this size are held in memory, hence the ceiling.
    @AssertTrue(message = "max-request-body must be between 1KB and 1MB")
    public boolean isMaxRequestBodyInRange() {
        return maxRequestBody == null
                || maxRequestBody.toBytes() >= 1024 && maxRequestBody.toBytes() <= 1024 * 1024;
    }
}
