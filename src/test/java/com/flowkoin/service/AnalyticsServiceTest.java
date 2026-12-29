package com.flowkoin.service;

import com.flowkoin.exception.InvalidRequestException;
import com.flowkoin.model.account.AccountType;
import com.flowkoin.model.category.CategoryType;
import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.repository.AnalyticsRepository;
import com.flowkoin.service.AnalyticsReport.TrendInterval;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import static com.flowkoin.service.AnalyticsReport.TrendInterval.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * The fixtures give the user 2000 PEN and a bill of 500 due on December 5.
 * It is the evening of December 15 in Lima, and already the 16th in UTC.
 */
class AnalyticsServiceTest extends FinancialIntegrationTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);
    private static final LocalDate YEAR = LocalDate.of(2026, 1, 1);
    private static final LocalDate NEXT_YEAR = LocalDate.of(2027, 1, 1);

    @Autowired private AnalyticsRepository analyticsRepository;
    private AnalyticsService analytics;

    @BeforeEach
    void fixClock() {
        ZoneId lima = ZoneId.of("America/Lima");
        analytics = new AnalyticsService(analyticsRepository,
                Clock.fixed(TODAY.atTime(21, 0).atZone(lima).toInstant(), lima));
    }

    // ==========================================
    // WHAT COUNTS
    // ==========================================

    @Test
    void shouldCountOnlyConfirmedMovements() {
        income(cash, "100", DATE, CONFIRMED);
        expense(cash, "30");
        expense(cash, "1", DATE, PENDING, null);
        lifecycleService.cancelTransaction(userId, expense(cash, "2", DATE, PENDING, null), "No");
        lifecycleService.reverseTransaction(userId, expense(cash, "4"), "Wrong");
        transfer(cash, bank, "500", DATE);

        assertEquals(List.of("PEN +100.0000 -30.0000"), cashFlow(YEAR, NEXT_YEAR));
        assertEquals(List.of("PEN 2070.0000 0.0000"), balances(TODAY));
    }

    @Test
    void shouldReturnNothingForTransfersAlone() {
        transfer(cash, bank, "500", DATE);

        assertEquals(List.of(), cashFlow(YEAR, NEXT_YEAR));
        assertEquals(List.of(), categories());
        assertEquals(List.of(), trend(YEAR, NEXT_YEAR, MONTH));
        assertEquals(List.of("PEN 2000.0000 0.0000"), balances(TODAY));
    }

    @Test
    void shouldIgnoreMovementsAfterToday() {
        income(cash, "1", TODAY, CONFIRMED);
        income(cash, "10", TODAY.plusDays(1), CONFIRMED);

        assertEquals(List.of("PEN +1.0000 -0.0000"), cashFlow(YEAR, NEXT_YEAR));
        assertEquals(List.of("PEN 2001.0000 0.0000"), balances(TODAY));
        assertEquals(TODAY, analytics.getCashFlow(userId, YEAR, NEXT_YEAR).period().asOfDate());
        assertEquals(TODAY, analytics.getCurrentBalances(userId).date());
    }

    @Test
    void shouldIncludeStartAndExcludeEnd() {
        for (int day = 1; day <= 4; day++) {
            income(cash, "1" + "0".repeat(day - 1), LocalDate.of(2026, 11, day), CONFIRMED);
        }
        assertEquals(List.of("PEN +110.0000 -0.0000"),
                cashFlow(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 4)));
    }

    // Reversing changes the past: the record is treated as if it never counted.
    @Test
    void shouldRecalculatePastAfterReversal() {
        UUID wrong = expense(cash, "40", LocalDate.of(2026, 3, 1), CONFIRMED, null);
        LocalDate then = LocalDate.of(2026, 3, 31);
        assertEquals(List.of("PEN 1960.0000 0.0000"), balances(then));

        lifecycleService.reverseTransaction(userId, wrong, "Wrong");

        assertEquals(List.of("PEN 2000.0000 0.0000"), balances(then));
        assertEquals(List.of(), cashFlow(YEAR, NEXT_YEAR));
    }

    @Test
    void shouldCountBillPaymentOnce() {
        payBill(cash, "200", null);
        assertEquals(List.of("PEN +0.0000 -200.0000"), cashFlow(YEAR, NEXT_YEAR));
        assertEquals(List.of("EXPENSE null 200.0000 x1"), categories());
    }

    // ==========================================
    // BALANCES
    // ==========================================

    @Test
    void shouldSeparateInactiveAccountsByTheirCurrentState() {
        expense(bank, "100");
        accountService.deactivateAccount(userId, bank, 0L);

        assertEquals(List.of("PEN 1000.0000 900.0000"), balances(TODAY));
        // It was active on that day; the state is the current one.
        assertEquals(List.of("PEN 1000.0000 1000.0000"), balances(YEAR));
        assertEquals(List.of("PEN +0.0000 -100.0000"), cashFlow(YEAR, NEXT_YEAR));
    }

    @Test
    void shouldRejectFutureBalance() {
        assertThrows(InvalidRequestException.class,
                () -> analytics.getBalancesAt(userId, TODAY.plusDays(1)));
    }

    // Each amount fits in 15 digits, their total does not.
    @Test
    void shouldNotLimitOrRoundTotals() {
        String most = "999999999999999.9999";
        UUID first = account("USD", most);
        account("USD", most);
        income(first, most, DATE, CONFIRMED);
        income(first, most, DATE, CONFIRMED);
        income(first, "0.0001", DATE, CONFIRMED);

        assertEquals("USD 3999999999999999.9997 0.0000", balances(TODAY).get(1));
        assertEquals(List.of("USD +1999999999999999.9999 -0.0000"), cashFlow(YEAR, NEXT_YEAR));
        assertEquals("1999999999999999.9999", analytics.getDashboard(userId).items().get(1)
                .income().toPlainString());
        assertEquals("1999999999999999.9999", trend(YEAR, NEXT_YEAR, MONTH).getFirst()
                .points().getLast().income().toPlainString());
    }

    // ==========================================
    // CATEGORIES
    // ==========================================

    @Test
    void shouldOrderCategoriesAndUseCurrentNames() {
        UUID other = categoryService.createCategory(userId, "Other", CategoryType.EXPENSE).getId();
        categorized(expenseCategory, "10");
        categorized(other, "10");
        categorized(other, "5");
        expense(cash, "12");
        transactionService.registerIncome(userId, cash, incomeCategory, BigDecimal.ONE,
                DATE, null, CONFIRMED, null);
        categoryService.renameCategory(userId, expenseCategory, "Renamed", 0L);

        assertEquals(List.of("EXPENSE Other 15.0000 x2", "EXPENSE null 12.0000 x1",
                "EXPENSE Renamed 10.0000 x1", "INCOME INCOME 1.0000 x1"), categories());
    }

    // Equal amounts are ordered by category ID, those without one last.
    @Test
    void shouldOrderEqualCategoriesByIdentifier() {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            UUID id = categoryService.createCategory(userId, "C" + i, CategoryType.EXPENSE).getId();
            ids.add(id);
            categorized(id, "10");
        }
        expense(cash, "10");
        // PostgreSQL compares the bytes, as the text does.
        ids.sort(Comparator.comparing(UUID::toString));
        ids.add(null);

        assertEquals(ids, analytics.getCategoryBreakdown(userId, YEAR, NEXT_YEAR).items().stream()
                .map(row -> row.getCategoryId()).toList());
    }

    // ==========================================
    // TRENDS
    // ==========================================

    // The first and last months are cut to the period, and one in the middle is empty.
    @Test
    void shouldCutMonthsToThePeriod() {
        income(cash, "1", LocalDate.of(2026, 8, 14), CONFIRMED);
        income(cash, "2", LocalDate.of(2026, 8, 15), CONFIRMED);
        income(cash, "4", LocalDate.of(2026, 10, 9), CONFIRMED);
        income(cash, "8", LocalDate.of(2026, 10, 10), CONFIRMED);

        assertEquals(List.of("2026-08-15/2026-09-01 2.0000", "2026-09-01/2026-10-01 0.0000",
                        "2026-10-01/2026-10-10 4.0000"),
                points(LocalDate.of(2026, 8, 15), LocalDate.of(2026, 10, 10), MONTH));
    }

    // The current month keeps its end but counts only up to today.
    @Test
    void shouldStopTrendsAtToday() {
        income(cash, "1", TODAY, CONFIRMED);
        income(cash, "2", TODAY.plusDays(1), CONFIRMED);
        income(cash, "4", LocalDate.of(2027, 1, 2), CONFIRMED);

        assertEquals(List.of("2026-11-30/2026-12-01 0.0000", "2026-12-01/2027-01-01 1.0000"),
                points(LocalDate.of(2026, 11, 30), LocalDate.of(2027, 3, 1), MONTH));
        assertEquals(List.of("2026-12-14/2026-12-15 0.0000", "2026-12-15/2026-12-16 1.0000"),
                points(TODAY.minusDays(1), TODAY.plusDays(9), DAY));
    }

    @Test
    void shouldReturnNothingWithoutMovementsInPeriod() {
        income(cash, "1", TODAY.plusDays(1), CONFIRMED);
        for (TrendInterval interval : TrendInterval.values()) {
            assertEquals(List.of(), trend(TODAY.plusDays(1), TODAY.plusDays(5), interval));
            assertEquals(List.of(), trend(YEAR, YEAR.plusMonths(2), interval));
        }
        assertEquals(List.of(), cashFlow(TODAY.plusDays(1), TODAY.plusDays(5)));
    }

    @Test
    void shouldIncludeLeapDay() {
        income(cash, "1", LocalDate.of(2024, 2, 29), CONFIRMED);
        assertEquals(List.of("2024-02-28/2024-02-29 0.0000", "2024-02-29/2024-03-01 1.0000",
                        "2024-03-01/2024-03-02 0.0000"),
                points(LocalDate.of(2024, 2, 28), LocalDate.of(2024, 3, 2), DAY));
        assertEquals(List.of("2024-02-01/2024-03-01 1.0000"),
                points(LocalDate.of(2024, 2, 1), LocalDate.of(2024, 3, 1), MONTH));
    }

    @Test
    void shouldGiveEveryCurrencyTheSamePoints() {
        income(account("USD", "0"), "1", LocalDate.of(2026, 10, 3), CONFIRMED);
        income(cash, "1", DATE, CONFIRMED);

        List<AnalyticsReport.CurrencyTrend> trend = trend(YEAR, NEXT_YEAR, MONTH);
        assertEquals(List.of("PEN", "USD"),
                trend.stream().map(AnalyticsReport.CurrencyTrend::currency).toList());
        assertEquals(12, trend.getFirst().points().size());
        assertEquals(trend.getFirst().points().stream().map(AnalyticsReport.TrendPoint::startDate).toList(),
                trend.getLast().points().stream().map(AnalyticsReport.TrendPoint::startDate).toList());
    }

    @Test
    void shouldLimitTrendPoints() {
        LocalDate start = LocalDate.of(2020, 1, 1);
        assertDoesNotThrow(() -> trend(start, start.plusDays(366), DAY));
        assertThrows(InvalidRequestException.class, () -> trend(start, start.plusDays(367), DAY));

        // Partly covered months count as one.
        LocalDate middle = LocalDate.of(2010, 1, 20);
        assertDoesNotThrow(() -> trend(middle, LocalDate.of(2020, 1, 1), MONTH));
        assertThrows(InvalidRequestException.class,
                () -> trend(middle, LocalDate.of(2020, 1, 2), MONTH));
    }

    // ==========================================
    // BILLS
    // ==========================================

    @Test
    void shouldSummarizeBills() {
        payBill(cash, "100", null);
        billPaymentService.registerPayment(
                userId, bill, cash, new BigDecimal("50"), TODAY.plusDays(1), null);
        billService.createBill(userId, "Due today", null, BigDecimal.TEN, "PEN", TODAY);
        billService.createBill(userId, "No date", null, BigDecimal.ONE, "USD", null);
        UUID cancelled = billService.createBill(userId, "Old", null, BigDecimal.TEN, "EUR", DATE).getId();
        billService.cancelBill(userId, cancelled, "Mistake", 0L);

        assertEquals(List.of("PEN 410.0000 360.0000 400.0000 2 1", "USD 1.0000 1.0000 0.0000 1 0"),
                analytics.getBillSummary(userId).items().stream().map(row -> String.join(" ",
                        row.getCurrency(), row.getOutstanding().toPlainString(),
                        row.getPayable().toPlainString(), row.getOverdue().toPlainString(),
                        "" + row.getOutstandingCount(), "" + row.getOverdueCount())).toList());
    }

    // ==========================================
    // RECONCILIATION
    // ==========================================

    /**
     * Random but repeatable history in two currencies. Every total is compared
     * with the ones that the older services calculate row by row.
     */
    @Test
    void shouldReconcileWithEveryOtherTotal() {
        Random random = new Random(7);
        Map<String, List<UUID>> accounts = Map.of(
                "PEN", List.of(account("PEN", "123.4567"), account("PEN", "-50"), cash, bank, card),
                "USD", List.of(account("USD", "0.0001"), account("USD", "77")));
        for (List<UUID> owned : accounts.values()) {
            owned.forEach(id -> income(id, "90000", YEAR, CONFIRMED));
        }
        for (int i = 0; i < 150; i++) {
            List<UUID> owned = accounts.get(random.nextInt(3) == 0 ? "USD" : "PEN");
            UUID account = owned.get(random.nextInt(owned.size()));
            LocalDate date = YEAR.plusDays(1 + random.nextInt(360));
            String amount = BigDecimal.valueOf(1 + random.nextInt(5_000_000), 4).toPlainString();
            TransactionStatus status = random.nextInt(6) == 0 ? PENDING : CONFIRMED;
            UUID id = switch (random.nextInt(4)) {
                case 0 -> transfer(account, owned.get((owned.indexOf(account) + 1) % owned.size()), amount, date);
                case 1 -> income(account, amount, date, status);
                default -> transactionService.registerExpense(userId, account,
                        random.nextBoolean() ? expenseCategory : null, new BigDecimal(amount),
                        date, null, status, null).transaction().getId();
            };
            if (random.nextInt(8) == 0 && load(id).getStatus() == CONFIRMED) {
                lifecycleService.reverseTransaction(userId, id, "Wrong");
            }
        }
        payBill(accounts.get("PEN").getFirst(), "123.45", null);

        LocalDate beginning = LocalDate.of(1900, 1, 1);
        for (LocalDate date : List.of(YEAR.minusDays(1), YEAR, LocalDate.of(2026, 5, 17),
                LocalDate.of(2026, 6, 30), DATE, TODAY)) {
            Map<String, BigDecimal> closing = new HashMap<>();
            Map<String, BigDecimal> opening = new HashMap<>();
            accounts.forEach((currency, owned) -> owned.forEach(id -> {
                closing.merge(currency, accountService.getBalanceAt(userId, id, date).amount(), BigDecimal::add);
                opening.merge(currency, accountService.getAccount(userId, id).getOpeningBalance(), BigDecimal::add);
            }));
            var balances = analytics.getBalancesAt(userId, date).items();
            assertEquals(2, balances.size());
            for (var balance : balances) {
                String currency = balance.getCurrency();
                assertEquals(closing.get(currency), balance.getTotal(), currency + date);
                BigDecimal net = analytics.getCashFlow(userId, beginning, date.plusDays(1)).items().stream()
                        .filter(row -> row.getCurrency().equals(currency))
                        .map(row -> row.getIncome().subtract(row.getExpenses()))
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                assertEquals(0, opening.get(currency).add(net).compareTo(balance.getTotal()), currency + date);
            }
        }

        for (LocalDate[] period : new LocalDate[][]{{YEAR, NEXT_YEAR},
                {LocalDate.of(2026, 2, 11), LocalDate.of(2026, 9, 23)}, {DATE, LocalDate.of(2027, 1, 9)}}) {
            List<String> expected = cashFlow(period[0], period[1]);
            assertEquals(2, expected.size());
            assertEquals(expected, sums(trend(period[0], period[1], DAY)));
            assertEquals(expected, sums(trend(period[0], period[1], MONTH)));

            Map<String, BigDecimal> categories = new HashMap<>();
            analytics.getCategoryBreakdown(userId, period[0], period[1]).items().forEach(row ->
                    categories.merge(row.getCurrency() + row.getType(), row.getAmount(), BigDecimal::add));
            assertEquals(expected, List.of("PEN", "USD").stream().map(currency -> flow(currency,
                    categories.getOrDefault(currency + "INCOME", new BigDecimal("0.0000")),
                    categories.getOrDefault(currency + "EXPENSE", new BigDecimal("0.0000")))).toList());
        }
    }

    // ==========================================
    // HELPERS
    // ==========================================

    private UUID account(String currency, String openingBalance) {
        return accountService.createAccount(userId, "Extra", AccountType.CREDIT_CARD, null,
                currency, new BigDecimal(openingBalance)).getId();
    }

    private UUID transfer(UUID from, UUID to, String amount, LocalDate date) {
        return transactionService.registerTransfer(
                userId, from, to, new BigDecimal(amount), date, null).transaction().getId();
    }

    private void categorized(UUID category, String amount) {
        transactionService.registerExpense(userId, cash, category, new BigDecimal(amount),
                DATE, null, CONFIRMED, null);
    }

    private List<String> balances(LocalDate date) {
        return analytics.getBalancesAt(userId, date).items().stream().map(row -> String.join(" ",
                row.getCurrency(), row.getActive().toPlainString(), row.getInactive().toPlainString())).toList();
    }

    private List<String> cashFlow(LocalDate start, LocalDate end) {
        return analytics.getCashFlow(userId, start, end).items().stream()
                .map(row -> flow(row.getCurrency(), row.getIncome(), row.getExpenses())).toList();
    }

    private static String flow(String currency, BigDecimal income, BigDecimal expenses) {
        return currency + " +" + income.toPlainString() + " -" + expenses.toPlainString();
    }

    private List<String> categories() {
        return analytics.getCategoryBreakdown(userId, YEAR, NEXT_YEAR).items().stream()
                .map(row -> row.getType() + " " + row.getCategoryName() + " "
                        + row.getAmount().toPlainString() + " x" + row.getTransactionCount()).toList();
    }

    private List<AnalyticsReport.CurrencyTrend> trend(LocalDate start, LocalDate end, TrendInterval interval) {
        return analytics.getTrend(userId, start, end, interval).items();
    }

    private List<String> points(LocalDate start, LocalDate end, TrendInterval interval) {
        return trend(start, end, interval).getFirst().points().stream()
                .map(point -> point.startDate() + "/" + point.endDate() + " " + point.income().toPlainString())
                .toList();
    }

    private static List<String> sums(List<AnalyticsReport.CurrencyTrend> trend) {
        return trend.stream().map(row -> flow(row.currency(),
                row.points().stream().map(AnalyticsReport.TrendPoint::income).reduce(BigDecimal::add).orElseThrow(),
                row.points().stream().map(AnalyticsReport.TrendPoint::expenses).reduce(BigDecimal::add).orElseThrow()
        )).toList();
    }
}
