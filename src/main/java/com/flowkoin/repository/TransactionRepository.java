
package com.flowkoin.repository;

import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.repository.projection.TransactionLockTargets;
import com.flowkoin.repository.projection.TransactionTypeTotal;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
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
        ) AS amount,
            a.currency AS currency
        FROM accounts a
        WHERE a.id = :accountId
          AND a.user_id = :userId
        """, nativeQuery = true)
    Optional<ConfirmedBalance> findConfirmedAccountBalance(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId,
            @Param("asOfDate") LocalDate asOfDate
    );

    @Transactional(readOnly = true)
    @Query(value = """
    SELECT
        t.account_id AS "accountId",
        t.destination_account_id AS "destinationAccountId"
    FROM transactions t
    WHERE t.id = :transactionId
      AND t.user_id = :userId
    """, nativeQuery = true)
    Optional<TransactionLockTargets> findLockTargets(
            @Param("transactionId") UUID transactionId,
            @Param("userId") UUID userId
    );
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Transactional(propagation = Propagation.MANDATORY)
    @Query("""
    SELECT t
    FROM Transaction t
    WHERE t.id = :transactionId
      AND t.user.id = :userId
    """)
    Optional<Transaction> findByIdForUpdate(
            @Param("transactionId") UUID transactionId,
            @Param("userId") UUID userId
    );

    // ==========================================
    // LOWEST CONFIRMED BALANCE FROM A DATE ONWARD
    // ==========================================
    // End-of-day balance on :fromDate and on every later day
    // with movements. Earlier movements collapse into :fromDate.

    @Transactional(readOnly = true)
    @Query(value = """
            WITH movements AS (
                SELECT CAST(:fromDate AS DATE) AS day,
                       CAST(0 AS NUMERIC) AS amount
                UNION ALL
                SELECT GREATEST(t.transaction_date, CAST(:fromDate AS DATE)),
                       CASE
                           WHEN t.type = 'INCOME' THEN t.amount
                           WHEN t.type = 'TRANSFER'
                               AND t.destination_account_id = :accountId
                               THEN t.amount
                           ELSE -t.amount
                       END
                FROM transactions t
                WHERE t.user_id = :userId
                    AND t.status = 'CONFIRMED'
                    AND (
                        t.account_id = :accountId
                        OR t.destination_account_id = :accountId
                    )
            ),
            balances AS (
                SELECT SUM(SUM(m.amount)) OVER (ORDER BY m.day) AS balance
                FROM movements m
                GROUP BY m.day
            )
            SELECT a.opening_balance + (SELECT MIN(b.balance) FROM balances b)
            FROM accounts a
            WHERE a.id = :accountId
                AND a.user_id = :userId
            """, nativeQuery = true)
    Optional<BigDecimal> findLowestConfirmedBalanceFrom(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId,
            @Param("fromDate") LocalDate fromDate
    );

    // ==========================================
    // IDEMPOTENT REGISTRATION
    // ==========================================

    @Transactional(readOnly = true)
    Optional<Transaction> findByUser_IdAndIdempotencyKey(
            UUID userId,
            String idempotencyKey
    );

    // ==========================================
    // PENDING TRANSACTIONS OF AN ACCOUNT
    // ==========================================

    @Transactional(readOnly = true)
    @Query("""
            SELECT COUNT(t) > 0
            FROM Transaction t
            WHERE t.user.id = :userId
                AND t.status = com.flowkoin.model.transaction.TransactionStatus.PENDING
                AND (
                    t.account.id = :accountId
                    OR t.destinationAccount.id = :accountId
                )
            """)
    boolean existsPendingByAccount(
            @Param("userId") UUID userId,
            @Param("accountId") UUID accountId
    );
}
