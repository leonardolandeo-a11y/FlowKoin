package com.flowkoin.service;

import com.flowkoin.repository.projection.BillTotal;
import com.flowkoin.repository.projection.CashFlowTotal;
import com.flowkoin.repository.projection.CategoryTotal;
import com.flowkoin.repository.projection.CurrencyBalance;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Results of {@link AnalyticsService}. Currencies are never added together. */
public final class AnalyticsReport {

    private AnalyticsReport() {}

    public enum TrendInterval { DAY, MONTH }

    /** The dates requested, end exclusive. Nothing after asOfDate is counted. */
    public record Period(LocalDate startDate, LocalDate endDate, LocalDate asOfDate) {}

    public record Balances(LocalDate date, List<CurrencyBalance> items) {}

    public record CashFlow(Period period, List<CashFlowTotal> items) {}

    public record CategoryBreakdown(Period period, List<CategoryTotal> items) {}

    public record Trend(Period period, TrendInterval interval, List<CurrencyTrend> items) {}

    public record CurrencyTrend(String currency, List<TrendPoint> points) {}

    public record TrendPoint(
            LocalDate startDate, LocalDate endDate, BigDecimal income, BigDecimal expenses) {}

    public record BillSummary(LocalDate date, List<BillTotal> items) {}

    public record Dashboard(LocalDate date, LocalDate monthStart, List<CurrencySummary> items) {}

    /** Zero where the currency has no account, movement or bill. */
    public record CurrencySummary(
            String currency,
            BigDecimal activeBalance,
            BigDecimal inactiveBalance,
            BigDecimal income,
            BigDecimal expenses,
            BigDecimal outstanding,
            BigDecimal payable,
            BigDecimal overdue,
            long outstandingCount,
            long overdueCount
    ) {}
}
