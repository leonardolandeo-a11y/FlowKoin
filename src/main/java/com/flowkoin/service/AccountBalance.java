package com.flowkoin.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** End-of-day balance of an account. */
public record AccountBalance(UUID accountId, LocalDate date, BigDecimal amount, String currency) {}
