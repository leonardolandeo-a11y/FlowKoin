package com.flowkoin.web;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flowkoin.model.transaction.TransactionType;
import com.flowkoin.repository.projection.BillTotal;
import com.flowkoin.repository.projection.CashFlowTotal;
import com.flowkoin.repository.projection.CategoryTotal;
import com.flowkoin.repository.projection.CurrencyBalance;
import com.flowkoin.service.AnalyticsReport;
import com.flowkoin.service.AnalyticsReport.TrendInterval;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Every amount belongs to one currency, and items are ordered by it. */
final class AnalyticsResponses {

    private AnalyticsResponses() {}

    // ==========================================
    // DASHBOARD
    // ==========================================

    @Schema(name = "DashboardResponse")
    record DashboardView(LocalDate date, LocalDate monthStart, List<Summary> items) {

        static DashboardView from(AnalyticsReport.Dashboard dashboard) {
            return new DashboardView(dashboard.date(), dashboard.monthStart(),
                    dashboard.items().stream().map(Summary::from).toList());
        }
    }

    @Schema(name = "CurrencySummary")
    record Summary(
            String currency,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalBalance,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal activeBalance,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal inactiveBalance,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal income,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal expenses,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal netCashFlow,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal outstandingAmount,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal payableAmount,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal overdueAmount,
            long outstandingCount,
            long overdueCount
    ) {
        static Summary from(AnalyticsReport.CurrencySummary row) {
            return new Summary(
                    row.currency(), row.activeBalance().add(row.inactiveBalance()),
                    row.activeBalance(), row.inactiveBalance(),
                    row.income(), row.expenses(), row.income().subtract(row.expenses()),
                    row.outstanding(), row.payable(), row.overdue(),
                    row.outstandingCount(), row.overdueCount()
            );
        }
    }

    // ==========================================
    // BALANCES AND BILLS
    // ==========================================

    @Schema(name = "BalancesResponse")
    record Balances(LocalDate date, List<Balance> items) {

        static Balances from(AnalyticsReport.Balances balances) {
            return new Balances(balances.date(), balances.items().stream().map(Balance::from).toList());
        }
    }

    @Schema(name = "CurrencyBalance")
    record Balance(
            String currency,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalBalance,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal activeBalance,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal inactiveBalance
    ) {
        static Balance from(CurrencyBalance row) {
            return new Balance(row.getCurrency(), row.getTotal(), row.getActive(), row.getInactive());
        }
    }

    @Schema(name = "BillSummaryResponse")
    record Bills(LocalDate date, List<BillAmounts> items) {

        static Bills from(AnalyticsReport.BillSummary summary) {
            return new Bills(summary.date(), summary.items().stream().map(BillAmounts::from).toList());
        }
    }

    @Schema(name = "CurrencyBills")
    record BillAmounts(
            String currency,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal outstandingAmount,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal payableAmount,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal overdueAmount,
            long outstandingCount,
            long overdueCount
    ) {
        static BillAmounts from(BillTotal row) {
            return new BillAmounts(row.getCurrency(), row.getOutstanding(), row.getPayable(),
                    row.getOverdue(), row.getOutstandingCount(), row.getOverdueCount());
        }
    }

    // ==========================================
    // PERIODS
    // ==========================================

    @Schema(name = "CashFlowResponse")
    record CashFlow(LocalDate startDate, LocalDate endDate, LocalDate asOfDate, List<Flow> items) {

        static CashFlow from(AnalyticsReport.CashFlow cashFlow) {
            AnalyticsReport.Period period = cashFlow.period();
            return new CashFlow(period.startDate(), period.endDate(), period.asOfDate(),
                    cashFlow.items().stream().map(Flow::from).toList());
        }
    }

    @Schema(name = "CurrencyCashFlow")
    record Flow(
            String currency,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal income,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal expenses,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal netCashFlow
    ) {
        static Flow from(CashFlowTotal row) {
            return new Flow(row.getCurrency(), row.getIncome(), row.getExpenses(),
                    row.getIncome().subtract(row.getExpenses()));
        }
    }

    @Schema(name = "CategoryBreakdownResponse")
    record Categories(LocalDate startDate, LocalDate endDate, LocalDate asOfDate, List<Category> items) {

        static Categories from(AnalyticsReport.CategoryBreakdown breakdown) {
            AnalyticsReport.Period period = breakdown.period();
            return new Categories(period.startDate(), period.endDate(), period.asOfDate(),
                    breakdown.items().stream().map(Category::from).toList());
        }
    }

    @Schema(name = "CategoryAmount")
    record Category(
            String currency,
            @Schema(allowableValues = {"INCOME", "EXPENSE"}) TransactionType type,
            @Schema(types = {"string", "null"}) UUID categoryId,
            @Schema(types = {"string", "null"}) String categoryName,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal amount,
            long transactionCount
    ) {
        static Category from(CategoryTotal row) {
            return new Category(row.getCurrency(), row.getType(), row.getCategoryId(),
                    row.getCategoryName(), row.getAmount(), row.getTransactionCount());
        }
    }

    @Schema(name = "TrendResponse")
    record Trend(
            LocalDate startDate, LocalDate endDate, LocalDate asOfDate, TrendInterval interval,
            List<CurrencyPoints> items
    ) {
        static Trend from(AnalyticsReport.Trend trend) {
            AnalyticsReport.Period period = trend.period();
            return new Trend(period.startDate(), period.endDate(), period.asOfDate(), trend.interval(),
                    trend.items().stream().map(CurrencyPoints::from).toList());
        }
    }

    @Schema(name = "CurrencyTrend")
    record CurrencyPoints(String currency, List<Point> points) {

        static CurrencyPoints from(AnalyticsReport.CurrencyTrend trend) {
            return new CurrencyPoints(trend.currency(), trend.points().stream().map(Point::from).toList());
        }
    }

    @Schema(name = "TrendPoint")
    record Point(
            LocalDate startDate,
            LocalDate endDate,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal income,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal expenses,
            @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal netCashFlow
    ) {
        static Point from(AnalyticsReport.TrendPoint point) {
            return new Point(point.startDate(), point.endDate(), point.income(), point.expenses(),
                    point.income().subtract(point.expenses()));
        }
    }
}
