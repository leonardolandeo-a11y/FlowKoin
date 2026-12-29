package com.flowkoin.model.common;


import com.flowkoin.exception.InvalidRequestException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Currency;
import java.util.Objects;

public final class DomainValidation {

    private DomainValidation(){}

    public static String requiredText(
            String value,
            String field,
            int maxLength
    ) {
        String normalized = Objects.requireNonNull(value, field + " is required").strip();

        if (normalized.isEmpty()) {
            throw new InvalidRequestException(field + " cannot be empty");
        }

        // PostgreSQL text cannot hold it.
        if (normalized.indexOf('\0') >= 0) {
            throw new InvalidRequestException(field + " contains an invalid character");
        }

        if (normalized.length() > maxLength) {
            throw new InvalidRequestException(field + " exceeds maximum length");
        }

        return normalized;
    }

    public static BigDecimal money(BigDecimal value) {

        BigDecimal normalized = Objects.requireNonNull(value).setScale(4, RoundingMode.UNNECESSARY);

        if (normalized.precision() > 19) {
            throw new InvalidRequestException("Invalid monetary precision");
        }

        return normalized;
    }

    public static BigDecimal positiveMoney(BigDecimal value) {
        BigDecimal normalized = money(value);
        if (normalized.signum() <= 0) {
            throw new InvalidRequestException("Amount must be greater than zero");
        }
        return normalized;
    }

    public static String currency(String value) {
        Objects.requireNonNull(value);

        try {
            return Currency.getInstance(value).getCurrencyCode();
        } catch (IllegalArgumentException exception) {
            throw new InvalidRequestException("Unknown currency");
        }
    }

    // PostgreSQL keeps microseconds; without this the stored value would differ.
    public static Instant timestamp(Instant time) {
        return time.truncatedTo(ChronoUnit.MICROS);
    }
}
