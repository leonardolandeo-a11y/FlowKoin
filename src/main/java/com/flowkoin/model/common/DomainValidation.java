package com.flowkoin.model.common;


import java.math.BigDecimal;
import java.math.RoundingMode;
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
            throw new IllegalArgumentException(field + " cannot be empty");
        }

        if (normalized.length() > maxLength) {
            throw new IllegalArgumentException(field + " exceeds maximum length");
        }

        return normalized;
    }

    public static BigDecimal money(BigDecimal value) {

        BigDecimal normalized = Objects.requireNonNull(value).setScale(4, RoundingMode.UNNECESSARY);

        if (normalized.precision() > 19) {
            throw new IllegalArgumentException("Invalid monetary precision");
        }

        return normalized;
    }

    public static BigDecimal positiveMoney(BigDecimal value) {
        BigDecimal normalized = money(value);
        if (normalized.signum() <= 0) {
            throw new IllegalArgumentException("Amount must be greater than zero");
        }
        return normalized;
    }

    public static String currency(String value) {
        return Currency.getInstance(Objects.requireNonNull(value)).getCurrencyCode();
    }
}
