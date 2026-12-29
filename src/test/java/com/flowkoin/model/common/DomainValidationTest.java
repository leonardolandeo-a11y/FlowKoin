package com.flowkoin.model.common;

import com.flowkoin.exception.InvalidRequestException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class DomainValidationTest {

    @Test
    void shouldNormalizeMoneyToFourDecimals() {
        assertEquals(new BigDecimal("10.5000"), DomainValidation.money(new BigDecimal("10.5")));
        assertEquals(new BigDecimal("10.0000"), DomainValidation.money(new BigDecimal("10.000000")));
    }

    @Test
    void shouldRejectExcessDecimalsInsteadOfRounding() {
        assertThrows(ArithmeticException.class, () -> DomainValidation.money(new BigDecimal("0.00001")));
    }

    @Test
    void shouldRejectAmountsBeyondColumnPrecision() {
        assertDoesNotThrow(() -> DomainValidation.money(new BigDecimal("999999999999999.9999")));
        assertThrows(IllegalArgumentException.class,
                () -> DomainValidation.money(new BigDecimal("1000000000000000")));
    }

    @Test
    void shouldRequirePositiveMoney() {
        assertThrows(IllegalArgumentException.class, () -> DomainValidation.positiveMoney(BigDecimal.ZERO));
        assertThrows(IllegalArgumentException.class, () -> DomainValidation.positiveMoney(new BigDecimal("-1")));
    }

    @Test
    void shouldStripAndBoundText() {
        assertEquals("abc", DomainValidation.requiredText("  abc ", "Field", 3));
        assertThrows(IllegalArgumentException.class, () -> DomainValidation.requiredText("  ", "Field", 3));
        assertThrows(IllegalArgumentException.class, () -> DomainValidation.requiredText("abcd", "Field", 3));
    }

    @Test
    void shouldExplainRejectedText() {
        assertEquals("Name contains an invalid character", assertThrows(InvalidRequestException.class,
                () -> DomainValidation.requiredText("a\0b", "Name", 10)).getMessage());
        assertEquals("Unknown currency", assertThrows(InvalidRequestException.class,
                () -> DomainValidation.currency("ZZZ")).getMessage());
    }
}
