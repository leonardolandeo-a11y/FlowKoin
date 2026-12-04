
package com.flowkoin.repository;

import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.repository.projection.TransactionTypeTotal;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface TransactionRepository extends JpaRepository<Transaction, UUID> {
    // ==========================================
    // TRANSACTION OWNERSHIP
    // ==========================================

    @Transactional(readOnly = true)
    Optional<Transaction> findByIdAndUser_Id(
            UUID id,
            UUID userId
    );


    // ==========================================
    // USER TRANSACTION HISTORY
    // ==========================================

    @Transactional(readOnly = true)
    Page<Transaction> findAllByUser_IdAndTransactionDateGreaterThanEqualAndTransactionDateLessThanOrderByTransactionDateDescCreatedAtDescIdAsc(
            UUID userId,
            LocalDate startDate,
            LocalDate endDate,
            Pageable pageable
    );


    // ==========================================
    // ACCOUNT TRANSACTION HISTORY
    // ==========================================

    @Transactional(readOnly = true)
    @Query(
            value = """
            SELECT t
            FROM Transaction t
            LEFT JOIN t.destinationAccount d
            WHERE t.user.id = :userId
              AND (
                  t.account.id = :accountId
                  OR d.id = :accountId
              )
              AND t.transactionDate >= :startDate
              AND t.transactionDate < :endDate
            ORDER BY
                t.transactionDate DESC,
                t.createdAt DESC,
                t.id ASC
            """,
            countQuery = """
            SELECT COUNT(t)
            FROM Transaction t
            LEFT JOIN t.destinationAccount d
            WHERE t.user.id = :userId
              AND (
                  t.account.id = :accountId
                  OR d.id = :accountId
              )
              AND t.transactionDate >= :startDate
              AND t.transactionDate < :endDate
            """
    )
    Page<Transaction> findAccountHistory(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate,
            Pageable pageable
    );


    // ==========================================
    // CONFIRMED INCOME AND EXPENSE TOTALS
    // ==========================================

    @Transactional(readOnly = true)
    @Query("""
        SELECT
            t.type AS type,
            SUM(t.amount) AS total
        FROM Transaction t
        WHERE t.user.id = :userId
          AND t.currency = :currency
          AND t.status =
              com.flowkoin.model.transaction.TransactionStatus.CONFIRMED
          AND t.type IN (
              com.flowkoin.model.transaction.TransactionType.INCOME,
              com.flowkoin.model.transaction.TransactionType.EXPENSE
          )
          AND t.transactionDate >= :startDate
          AND t.transactionDate < :endDate
        GROUP BY t.type
        """)
    List<TransactionTypeTotal> findConfirmedTotalsByType(
            @Param("userId") UUID userId,
            @Param("currency") String currency,
            @Param("startDate") LocalDate startDate,
            @Param("endDate") LocalDate endDate
    );


    // ==========================================
    // CONFIRMED ACCOUNT BALANCE
    // ==========================================

    @Transactional(readOnly = true)
    @Query(value = """
        SELECT a.opening_balance + COALESCE(
            (
                SELECT SUM(
                    CASE
                        WHEN t.type = 'INCOME'
                            THEN t.amount

                        WHEN t.type = 'EXPENSE'
                            THEN -t.amount

                        WHEN t.type = 'TRANSFER'
                             AND t.destination_account_id = a.id
                            THEN t.amount

                        WHEN t.type = 'TRANSFER'
                             AND t.account_id = a.id
                            THEN -t.amount

                        ELSE 0
                    END
                )
                FROM transactions t
                WHERE t.user_id = a.user_id
                  AND t.currency = a.currency
                  AND t.status = 'CONFIRMED'
                  AND t.transaction_date <= :asOfDate
                  AND (
                      t.account_id = a.id
                      OR t.destination_account_id = a.id
                  )
            ),
            0
        )
        FROM accounts a
        WHERE a.id = :accountId
          AND a.user_id = :userId
        """, nativeQuery = true)
    Optional<BigDecimal> findConfirmedAccountBalance(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId,
            @Param("asOfDate") LocalDate asOfDate
    );
}
