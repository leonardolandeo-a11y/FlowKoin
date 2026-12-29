package com.flowkoin.web;

import com.flowkoin.service.AnalyticsReport.TrendInterval;
import com.flowkoin.service.AnalyticsService;
import com.flowkoin.service.AuthenticatedUser;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/** The contract is described in docs/adr/0009-financial-analytics.md. */
@Tag(name = "Analytics")
@RestController
@RequestMapping("/api/analytics")
class AnalyticsController {

    private static final String PERIOD = "`startDate` is inclusive and `endDate` exclusive. Only confirmed "
            + "transactions dated up to `asOfDate`, which is today, count. Transfers do not, and a bill "
            + "payment is an expense. ";

    private final AnalyticsService analyticsService;

    AnalyticsController(AnalyticsService analyticsService) {
        this.analyticsService = analyticsService;
    }

    // ==========================================
    // TODAY
    // ==========================================

    @Operation(operationId = "getDashboard",
            summary = "Get balances, cash flow of the month to date and bills, by currency",
            description = "Everything is read at the same moment. A currency appears when it has an account, "
                    + "a movement or a bill that is not cancelled, with zeros for the rest.")
    @GetMapping("/dashboard")
    AnalyticsResponses.DashboardView dashboard(@AuthenticationPrincipal AuthenticatedUser user) {
        return AnalyticsResponses.DashboardView.from(analyticsService.getDashboard(user.userId()));
    }

    // The service decides which day is today.
    @Operation(operationId = "getBalancesByCurrency",
            summary = "Get the total end-of-day balance of each currency, today by default",
            description = "Includes opening balances. `activeBalance` and `inactiveBalance` follow the current "
                    + "state of each account, also for past dates. The date cannot be in the future.")
    @GetMapping("/balances")
    AnalyticsResponses.Balances balances(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) @CalendarDate LocalDate date
    ) {
        return AnalyticsResponses.Balances.from(date == null
                ? analyticsService.getCurrentBalances(user.userId())
                : analyticsService.getBalancesAt(user.userId(), date));
    }

    @Operation(operationId = "getBillSummary",
            summary = "Get what is owed today, what can still be paid and what is overdue, by currency",
            description = "`outstandingAmount` ignores confirmed payments dated after `date`; `payableAmount` "
                    + "counts them. `overdueAmount` is the outstanding part of bills due before `date`. "
                    + "Cancelled bills are left out.")
    @GetMapping("/bills")
    AnalyticsResponses.Bills bills(@AuthenticationPrincipal AuthenticatedUser user) {
        return AnalyticsResponses.Bills.from(analyticsService.getBillSummary(user.userId()));
    }

    // ==========================================
    // PERIODS
    // ==========================================

    @Operation(operationId = "getCashFlow", summary = "Get income, expenses and their difference, by currency",
            description = PERIOD + "Opening balances are not income.")
    @GetMapping("/cash-flow")
    AnalyticsResponses.CashFlow cashFlow(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam @CalendarDate LocalDate startDate,
            @RequestParam @CalendarDate LocalDate endDate
    ) {
        return AnalyticsResponses.CashFlow.from(
                analyticsService.getCashFlow(user.userId(), startDate, endDate));
    }

    @Operation(operationId = "getCategoryBreakdown",
            summary = "Get income and expenses by currency and category, largest first",
            description = PERIOD + "Transactions without a category are added under a null one.")
    @GetMapping("/categories")
    AnalyticsResponses.Categories categories(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam @CalendarDate LocalDate startDate,
            @RequestParam @CalendarDate LocalDate endDate
    ) {
        return AnalyticsResponses.Categories.from(
                analyticsService.getCategoryBreakdown(user.userId(), startDate, endDate));
    }

    @Operation(operationId = "getCashFlowTrend", summary = "Get the cash flow of each day or calendar month",
            description = PERIOD + "At most 366 days or 120 months. The first and last month are cut to the "
                    + "period. Points without movements are zero, and none starts after `asOfDate`. "
                    + "Currencies without movements in the period are left out.")
    @GetMapping("/trends")
    AnalyticsResponses.Trend trends(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam @CalendarDate LocalDate startDate,
            @RequestParam @CalendarDate LocalDate endDate,
            @RequestParam TrendInterval interval
    ) {
        return AnalyticsResponses.Trend.from(
                analyticsService.getTrend(user.userId(), startDate, endDate, interval));
    }
}
