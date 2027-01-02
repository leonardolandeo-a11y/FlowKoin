package com.flowkoin.service;

import com.flowkoin.exception.InvalidRequestException;
import com.flowkoin.repository.AnalyticsRepository;
import com.flowkoin.repository.projection.BillTotal;
import com.flowkoin.repository.projection.CashFlowBucket;
import com.flowkoin.repository.projection.CashFlowTotal;
import com.flowkoin.repository.projection.CurrencyBalance;
import com.flowkoin.service.AnalyticsReport.Balances;
import com.flowkoin.service.AnalyticsReport.BillSummary;
import com.flowkoin.service.AnalyticsReport.CashFlow;
import com.flowkoin.service.AnalyticsReport.CategoryBreakdown;
import com.flowkoin.service.AnalyticsReport.CurrencySummary;
import com.flowkoin.service.AnalyticsReport.CurrencyTrend;
import com.flowkoin.service.AnalyticsReport.Dashboard;
import com.flowkoin.service.AnalyticsReport.Period;
import com.flowkoin.service.AnalyticsReport.Trend;
import com.flowkoin.service.AnalyticsReport.TrendInterval;
import com.flowkoin.service.AnalyticsReport.TrendPoint;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Read-only totals. They are calculated from the current records on every call,
 * so a reversal or a rename also changes the past. PostgreSQL adds everything.
 */
@Service
public class AnalyticsService {

    static final int MAX_DAYS = 366;
    static final int MAX_MONTHS = 120;

    private static final BigDecimal ZERO = new BigDecimal("0.0000");

    private final AnalyticsRepository analyticsRepository;
    private final Clock clock;

    AnalyticsService(AnalyticsRepository analyticsRepository, Clock clock) {
        this.analyticsRepository = analyticsRepository;
        this.clock = clock;
    }

    // ==========================================
    // BALANCES AND BILLS
    // ==========================================

    public Balances getCurrentBalances(UUID userId) {
        return getBalancesAt(userId, LocalDate.now(clock));
    }

    // End-of-day balances, as AccountService.getBalanceAt gives for each account.
    public Balances getBalancesAt(UUID userId, LocalDate date) {

        Objects.requireNonNull(userId, "User is required");
        Objects.requireNonNull(date, "Date is required");

        if (date.isAfter(LocalDate.now(clock))) {
            throw new InvalidRequestException("Balance date cannot be in the future");
        }
        return new Balances(date, analyticsRepository.findBalances(userId, date));
    }

    // Only for today: earlier totals and cancellations of a bill are not kept.
    public BillSummary getBillSummary(UUID userId) {
        Objects.requireNonNull(userId, "User is required");
        LocalDate today = LocalDate.now(clock);
        return new BillSummary(today, analyticsRepository.findBillTotals(userId, today));
    }

    // ==========================================
    // PERIODS
    // ==========================================

    public CashFlow getCashFlow(UUID userId, LocalDate startDate, LocalDate endDate) {
        Period period = period(userId, startDate, endDate);
        return new CashFlow(period, analyticsRepository.findCashFlow(userId, startDate, effectiveEnd(period)));
    }

    public CategoryBreakdown getCategoryBreakdown(UUID userId, LocalDate startDate, LocalDate endDate) {
        Period period = period(userId, startDate, endDate);
        return new CategoryBreakdown(
                period, analyticsRepository.findCategoryTotals(userId, startDate, effectiveEnd(period)));
    }

    // Every currency has the same points, with zeros where it had no movements.
    public Trend getTrend(UUID userId, LocalDate startDate, LocalDate endDate, TrendInterval interval) {

        Period period = period(userId, startDate, endDate);
        Objects.requireNonNull(interval, "Interval is required");
        requireFewPoints(period, interval);

        Map<String, Map<LocalDate, CashFlowBucket>> currencies = analyticsRepository
                .findCashFlowBuckets(userId, startDate, effectiveEnd(period), interval.name())
                .stream()
                .collect(Collectors.groupingBy(CashFlowBucket::getCurrency, TreeMap::new,
                        Collectors.toMap(CashFlowBucket::getBucketStart, Function.identity())));

        List<CurrencyTrend> items = currencies.entrySet().stream()
                .map(entry -> new CurrencyTrend(entry.getKey(), points(period, interval, entry.getValue())))
                .toList();
        return new Trend(period, interval, items);
    }

    private Period period(UUID userId, LocalDate startDate, LocalDate endDate) {
        Objects.requireNonNull(userId, "User is required");
        ServiceRequests.requirePeriod(startDate, endDate);
        return new Period(startDate, endDate, LocalDate.now(clock));
    }

    // Exclusive. Not after startDate when the whole period is in the future,
    // which matches no transaction.
    private static LocalDate effectiveEnd(Period period) {
        LocalDate tomorrow = period.asOfDate().plusDays(1);
        return period.endDate().isBefore(tomorrow) ? period.endDate() : tomorrow;
    }

    private static void requireFewPoints(Period period, TrendInterval interval) {
        boolean tooMany = switch (interval) {
            case DAY -> ChronoUnit.DAYS.between(period.startDate(), period.endDate()) > MAX_DAYS;
            // Counts calendar months, also those covered in part.
            case MONTH -> ChronoUnit.MONTHS.between(YearMonth.from(period.startDate()),
                    YearMonth.from(period.endDate().minusDays(1))) >= MAX_MONTHS;
        };
        if (tooMany) {
            throw new InvalidRequestException("A trend is limited to "
                    + MAX_DAYS + " days or " + MAX_MONTHS + " months");
        }
    }

    // The first and last month are cut to the period. Points that would start
    // after today are left out; the one that contains today keeps its end.
    private static List<TrendPoint> points(
            Period period, TrendInterval interval, Map<LocalDate, CashFlowBucket> buckets
    ) {
        List<TrendPoint> points = new ArrayList<>();
        LocalDate start = period.startDate();
        while (start.isBefore(effectiveEnd(period))) {
            LocalDate bucketStart = interval == TrendInterval.DAY ? start : start.withDayOfMonth(1);
            LocalDate next = interval == TrendInterval.DAY ? start.plusDays(1) : bucketStart.plusMonths(1);
            CashFlowBucket bucket = buckets.get(bucketStart);
            points.add(new TrendPoint(
                    start,
                    next.isBefore(period.endDate()) ? next : period.endDate(),
                    bucket == null ? ZERO : bucket.getIncome(),
                    bucket == null ? ZERO : bucket.getExpenses()
            ));
            start = next;
        }
        return points;
    }

    // ==========================================
    // DASHBOARD
    // ==========================================

    // Today and the month to date. Three statements in one snapshot: otherwise a
    // payment between them could leave the account but still be owed.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Dashboard getDashboard(UUID userId) {

        Objects.requireNonNull(userId, "User is required");
        LocalDate today = LocalDate.now(clock);
        LocalDate monthStart = today.withDayOfMonth(1);

        Map<String, CurrencyBalance> balances = byCurrency(
                analyticsRepository.findBalances(userId, today), CurrencyBalance::getCurrency);
        Map<String, CashFlowTotal> cashFlow = byCurrency(
                analyticsRepository.findCashFlow(userId, monthStart, today.plusDays(1)),
                CashFlowTotal::getCurrency);
        Map<String, BillTotal> bills = byCurrency(
                analyticsRepository.findBillTotals(userId, today), BillTotal::getCurrency);

        TreeSet<String> currencies = new TreeSet<>(balances.keySet());
        currencies.addAll(cashFlow.keySet());
        currencies.addAll(bills.keySet());

        return new Dashboard(today, monthStart, currencies.stream()
                .map(currency -> summary(currency, balances.get(currency),
                        cashFlow.get(currency), bills.get(currency)))
                .toList());
    }

    private static CurrencySummary summary(
            String currency, CurrencyBalance balance, CashFlowTotal cashFlow, BillTotal bills
    ) {
        return new CurrencySummary(
                currency,
                balance == null ? ZERO : balance.getActive(),
                balance == null ? ZERO : balance.getInactive(),
                cashFlow == null ? ZERO : cashFlow.getIncome(),
                cashFlow == null ? ZERO : cashFlow.getExpenses(),
                bills == null ? ZERO : bills.getOutstanding(),
                bills == null ? ZERO : bills.getPayable(),
                bills == null ? ZERO : bills.getOverdue(),
                bills == null ? 0 : bills.getOutstandingCount(),
                bills == null ? 0 : bills.getOverdueCount()
        );
    }

    private static <T> Map<String, T> byCurrency(List<T> rows, Function<T, String> currency) {
        return rows.stream().collect(Collectors.toMap(currency, Function.identity()));
    }
}
