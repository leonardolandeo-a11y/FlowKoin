package com.flowkoin.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * What is owed on a date, and the most that can still be paid. They differ by
 * the confirmed payments dated later, which only the second one counts.
 */
public record BillAmounts(
        UUID billId,
        LocalDate date,
        String currency,
        BigDecimal total,
        BigDecimal outstanding,
        BigDecimal payable
) {}
