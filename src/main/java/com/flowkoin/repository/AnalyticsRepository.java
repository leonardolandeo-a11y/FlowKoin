package com.flowkoin.repository;

import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.repository.projection.BillTotal;
import com.flowkoin.repository.projection.CashFlowBucket;
import com.flowkoin.repository.projection.CashFlowTotal;
import com.flowkoin.repository.projection.CategoryTotal;
import com.flowkoin.repository.projection.CurrencyBalance;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Totals per currency, each from one statement. Not a JpaRepository, so it has
 * no methods that write. Definitions are in docs/adr/0009-financial-analytics.md.
 *
 * <p>Zeros are written 0.0000 to have the four decimals of every amount. A SUM
 * of NUMERIC(19,4) has no limit of digits and keeps its decimals.
 */
@Transactional(readOnly = true)
public interface AnalyticsRepository extends Repository<Transaction, UUID> {

    // ==========================================
    // BALANCES
    // ==========================================

    // The balance of each account is the one of
    // TransactionRepository.findConfirmedAccountBalance.
    @Query(value = """
        SELECT b.currency AS currency,
               COALESCE(SUM(b.amount) FILTER (WHERE b.is_active), 0.0000) AS active,
               COALESCE(SUM(b.amount) FILTER (WHERE NOT b.is_active), 0.0000) AS inactive
        FROM (
            SELECT a.currency, a.is_active,
                   a.opening_balance + COALESCE(
                (
                    SELECT SUM(
                        CASE
                            WHEN t.type = 'INCOME'
                                 OR t.destination_account_id = a.id
                                THEN t.amount
                            ELSE -t.amount
                        END
                    )
                    FROM transactions t
                    WHERE t.user_id = a.user_id
                      AND t.status = 'CONFIRMED'
                      AND t.transaction_date <= :asOfDate
                      AND (
                          t.account_id = a.id
                          OR t.destination_account_id = a.id
                      )
                ),
                0
            ) AS amount
            FROM accounts a
            WHERE a.user_id = :userId
        ) b
        GROUP BY b.currency
        ORDER BY b.currency
        """, nativeQuery = true)
    List<CurrencyBalance> findBalances(
            @Param("userId") UUID userId,
            @Param("asOfDate") LocalDate asOfDate
    );


    // ==========================================
    // INCOME AND EXPENSES
    // ==========================================

    // startDate is inclusive and endDate exclusive in the three queries. A bill
    // payment is one of these expenses, and a transfer is neither type.
    @Query(value = """
        SELECT t.currency AS currency,
               COALESCE(SUM(t.amount) FILTER (WHERE t.type = 'INCOME'), 0.0000) AS income,
               COALESCE(SUM(t.amount) FILTER (WHERE t.type = 'EXPENSE'), 0.0000) AS expenses
        FROM transactions t
        WHERE t.user_id = :userId
          AND t.status = 'CONFIRMED'
          AND t.type IN ('INCOME', 'EXPENSE')
          AND t.transaction_date >= :startDate
          AND t.transaction_date < :endDate
        GROUP BY t.currency
        ORDER BY t.currency
        """, nativeQuery = true)
    List<CashFlowTotal> findCashFlow(
            @Param("userId") UUID userId,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate
    );

    // Without the cast to timestamp, date_trunc would use the zone of the session.
    @Query(value = """
        SELECT t.currency AS currency,
               CAST(date_trunc(:unit, CAST(t.transaction_date AS timestamp)) AS date) AS bucketStart,
               COALESCE(SUM(t.amount) FILTER (WHERE t.type = 'INCOME'), 0.0000) AS income,
               COALESCE(SUM(t.amount) FILTER (WHERE t.type = 'EXPENSE'), 0.0000) AS expenses
        FROM transactions t
        WHERE t.user_id = :userId
          AND t.status = 'CONFIRMED'
          AND t.type IN ('INCOME', 'EXPENSE')
          AND t.transaction_date >= :startDate
          AND t.transaction_date < :endDate
        GROUP BY 1, 2
        ORDER BY 1, 2
        """, nativeQuery = true)
    List<CashFlowBucket> findCashFlowBuckets(
            @Param("userId") UUID userId,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate,
            @Param("unit") String unit
    );

    // Adds first and looks up the names afterwards, once per category.
    @Query(value = """
        SELECT t.currency AS currency, t.type AS type,
               t.category_id AS categoryId, c.name AS categoryName,
               t.amount AS amount, t.transaction_count AS transactionCount
        FROM (
            SELECT currency, type, category_id,
                   SUM(amount) AS amount, COUNT(*) AS transaction_count
            FROM transactions
            WHERE user_id = :userId
              AND status = 'CONFIRMED'
              AND type IN ('INCOME', 'EXPENSE')
              AND transaction_date >= :startDate
              AND transaction_date < :endDate
            GROUP BY currency, type, category_id
        ) t
        LEFT JOIN categories c
            ON c.id = t.category_id
           AND c.user_id = :userId
        ORDER BY t.currency, t.type, t.amount DESC, t.category_id NULLS LAST
        """, nativeQuery = true)
    List<CategoryTotal> findCategoryTotals(
            @Param("userId") UUID userId,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate
    );


    // ==========================================
    // BILLS
    // ==========================================

    // Outstanding and overdue as in BillRepository; payable counts the confirmed
    // payments of any date, as BillPaymentRepository.findTotalConfirmedPaidAmount.
    @Query(value = """
        SELECT b.currency AS currency,
               SUM(b.total_amount - p.until_today) AS outstanding,
               SUM(b.total_amount - p.any_date) AS payable,
               COALESCE(SUM(b.total_amount - p.until_today)
                   FILTER (WHERE b.due_date < :asOfDate), 0.0000) AS overdue,
               COUNT(*) FILTER (WHERE b.total_amount > p.until_today) AS outstandingCount,
               COUNT(*) FILTER (WHERE b.total_amount > p.until_today
                   AND b.due_date < :asOfDate) AS overdueCount
        FROM bills b
        CROSS JOIN LATERAL (
            SELECT COALESCE(SUM(t.amount), 0) AS any_date,
                   COALESCE(SUM(t.amount)
                       FILTER (WHERE t.transaction_date <= :asOfDate), 0) AS until_today
            FROM bill_payments bp
            JOIN transactions t
                ON t.id = bp.transaction_id
            WHERE bp.bill_id = b.id
              AND t.type = 'EXPENSE'
              AND t.status = 'CONFIRMED'
        ) p
        WHERE b.user_id = :userId
          AND b.cancelled_at IS NULL
        GROUP BY b.currency
        ORDER BY b.currency
        """, nativeQuery = true)
    List<BillTotal> findBillTotals(
            @Param("userId") UUID userId,
            @Param("asOfDate") LocalDate asOfDate
    );
}
