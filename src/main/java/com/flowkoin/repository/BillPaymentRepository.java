
package com.flowkoin.repository;

import com.flowkoin.model.billing.BillPayment;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface BillPaymentRepository
        extends JpaRepository<BillPayment, UUID> {

    // ==========================================
    // PAYMENT OWNERSHIP
    // ==========================================

    @Transactional(readOnly = true)
    Optional<BillPayment> findByIdAndUser_Id(
            UUID id,
            UUID userId
    );

    // The bill is part of the condition: another bill of the user gives nothing.
    @Transactional(readOnly = true)
    @EntityGraph(attributePaths = "transaction")
    Optional<BillPayment> findByIdAndBill_IdAndUser_Id(
            UUID id,
            UUID billId,
            UUID userId
    );


    // ==========================================
    // TRANSACTION ASSOCIATION
    // ==========================================

    @Transactional(readOnly = true)
    @EntityGraph(attributePaths = "transaction")
    Optional<BillPayment> findByTransaction_IdAndUser_Id(
            UUID transactionId,
            UUID userId
    );

    @Transactional(readOnly = true)
    boolean existsByTransaction_IdAndUser_Id(
            UUID transactionId,
            UUID userId
    );


    // ==========================================
    // PAYMENT HISTORY
    // ==========================================

    @Transactional(readOnly = true)
    @EntityGraph(attributePaths = "transaction")
    @Query(
            value = """
            SELECT bp
            FROM BillPayment bp
            JOIN bp.transaction t
            WHERE bp.user.id = :userId
              AND bp.bill.id = :billId
            ORDER BY
                t.transactionDate DESC,
                t.createdAt DESC,
                bp.id ASC
            """,
            countQuery = """
            SELECT COUNT(bp)
            FROM BillPayment bp
            WHERE bp.user.id = :userId
              AND bp.bill.id = :billId
            """
    )
    Page<BillPayment> findPaymentHistory(
            @Param("userId") UUID userId,
            @Param("billId") UUID billId,
            Pageable pageable
    );


    // ==========================================
    // CONFIRMED PAYMENT AGGREGATION
    // ==========================================

    @Transactional(readOnly = true)
    @Query(value = """
        SELECT COALESCE(
            (
                SELECT SUM(t.amount)
                FROM bill_payments bp
                JOIN transactions t
                    ON t.id = bp.transaction_id
                WHERE bp.bill_id = b.id
                  AND t.type = 'EXPENSE'
                  AND t.status = 'CONFIRMED'
                  AND t.transaction_date <= :asOfDate
            ),
            0
        )
        FROM bills b
        WHERE b.id = :billId
          AND b.user_id = :userId
        """, nativeQuery = true)
    Optional<BigDecimal> findConfirmedPaidAmount(
            @Param("userId") UUID userId,
            @Param("billId") UUID billId,
            @Param("asOfDate") LocalDate asOfDate
    );


    @Transactional(readOnly = true)
    @Query(value = """
    SELECT COALESCE(
        (
            SELECT SUM(t.amount)
            FROM bill_payments bp
            JOIN transactions t
                ON t.id = bp.transaction_id
            WHERE bp.bill_id = b.id
              AND t.type = 'EXPENSE'
              AND t.status = 'CONFIRMED'
        ),
        0
    )
    FROM bills b
    WHERE b.id = :billId
      AND b.user_id = :userId
    """, nativeQuery = true)
    Optional<BigDecimal> findTotalConfirmedPaidAmount(
            @Param("userId") UUID userId,
            @Param("billId") UUID billId
    );


    @Transactional(readOnly = true)
    @Query("""
    SELECT bp.bill.id
    FROM BillPayment bp
    WHERE bp.transaction.id = :transactionId
      AND bp.user.id = :userId
    """)
    Optional<UUID> findBillIdByTransactionIdAndUserId(
            @Param("transactionId") UUID transactionId,
            @Param("userId") UUID userId
    );
}
