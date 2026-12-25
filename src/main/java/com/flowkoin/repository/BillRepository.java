
package com.flowkoin.repository;

import com.flowkoin.model.billing.Bill;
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
import java.util.Optional;
import java.util.UUID;

@Repository
public interface BillRepository extends JpaRepository<Bill, UUID> {

    // ==========================================
    // BILL OWNERSHIP
    // ==========================================

    @Transactional(readOnly = true)
    Optional<Bill> findByIdAndUser_Id(
            UUID id,
            UUID userId
    );


    // ==========================================
    // USER BILL HISTORY
    // ==========================================

    @Transactional(readOnly = true)
    Page<Bill> findAllByUser_IdOrderByCreatedAtDescIdAsc(
            UUID userId,
            Pageable pageable
    );


    // ==========================================
    // OUTSTANDING AMOUNT
    // ==========================================

    @Transactional(readOnly = true)
    @Query(value = """
        SELECT CASE WHEN b.cancelled_at IS NOT NULL THEN 0 ELSE
                b.total_amount - COALESCE(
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
                END
        FROM bills b
        WHERE b.id = :billId
          AND b.user_id = :userId
        """, nativeQuery = true)
    Optional<BigDecimal> findOutstandingAmount(
            @Param("userId") UUID userId,
            @Param("billId") UUID billId,
            @Param("asOfDate") LocalDate asOfDate
    );


    // ==========================================
    // OVERDUE BILLS
    // ==========================================

    @Transactional(readOnly = true)
    @Query(
            value = """
            SELECT b
            FROM Bill b
            WHERE b.user.id = :userId
              AND b.cancelledAt IS NULL
              AND b.dueDate < :asOfDate
              AND b.totalAmount > COALESCE(
                  (
                      SELECT SUM(t.amount)
                      FROM BillPayment bp
                      JOIN bp.transaction t
                      WHERE bp.bill = b
                        AND t.type =
                            com.flowkoin.model.transaction.TransactionType.EXPENSE
                        AND t.status =
                            com.flowkoin.model.transaction.TransactionStatus.CONFIRMED
                        AND t.transactionDate <= :asOfDate
                  ),
                  0
              )
            ORDER BY b.dueDate ASC, b.id ASC
            """,
            countQuery = """
            SELECT COUNT(b)
            FROM Bill b
            WHERE b.user.id = :userId
              AND b.cancelledAt IS NULL
              AND b.dueDate < :asOfDate
              AND b.totalAmount > COALESCE(
                  (
                      SELECT SUM(t.amount)
                      FROM BillPayment bp
                      JOIN bp.transaction t
                      WHERE bp.bill = b
                        AND t.type =
                            com.flowkoin.model.transaction.TransactionType.EXPENSE
                        AND t.status =
                            com.flowkoin.model.transaction.TransactionStatus.CONFIRMED
                        AND t.transactionDate <= :asOfDate
                  ),
                  0
              )
            """
    )
    Page<Bill> findOverdueBills(
            @Param("userId") UUID userId,
            @Param("asOfDate") LocalDate asOfDate,
            Pageable pageable
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Transactional(propagation = Propagation.MANDATORY)
    @Query("""
        SELECT b
        FROM Bill b
        WHERE b.id = :billId
          AND b.user.id = :userId
    """)
    Optional<Bill> findByIdForUpdate(
            @Param("billId") UUID billId,
            @Param("userId") UUID userId
    );
}
