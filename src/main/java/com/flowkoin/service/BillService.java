package com.flowkoin.service;

import com.flowkoin.exception.CancelledBillException;
import com.flowkoin.exception.ConfirmedPaymentsException;
import com.flowkoin.exception.ResourceNotFoundException;
import com.flowkoin.exception.TotalBelowPaidException;
import com.flowkoin.model.billing.Bill;
import com.flowkoin.model.billing.BillPayment;
import com.flowkoin.model.common.DomainValidation;
import com.flowkoin.model.user.User;
import com.flowkoin.repository.BillPaymentRepository;
import com.flowkoin.repository.BillRepository;
import com.flowkoin.repository.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

@Service
public class BillService {

    private final BillRepository billRepository;
    private final BillPaymentRepository billPaymentRepository;
    private final UserRepository userRepository;
    private final FinancialLockManager lockManager;
    private final Clock clock;

    BillService(
            BillRepository billRepository,
            BillPaymentRepository billPaymentRepository,
            UserRepository userRepository,
            FinancialLockManager lockManager,
            Clock clock
    ) {
        this.billRepository = billRepository;
        this.billPaymentRepository = billPaymentRepository;
        this.userRepository = userRepository;
        this.lockManager = lockManager;
        this.clock = clock;
    }

    // ==========================================
    // BILL CREATION
    // ==========================================

    // description and dueDate are optional.
    @Transactional
    public UUID createBill(
            UUID userId,
            String name,
            String description,
            BigDecimal totalAmount,
            String currency,
            LocalDate dueDate
    ) {

        User user = ServiceRequests.activeUser(userRepository, userId);

        return billRepository.saveAndFlush(
                new Bill(user, name, description, totalAmount, currency, dueDate)
        ).getId();
    }

    // ==========================================
    // BILL QUERIES
    // ==========================================

    public Bill getBill(UUID userId, UUID billId) {

        requireIdentifiers(userId, billId);

        return billRepository.findByIdAndUser_Id(billId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Bill not found"));
    }

    // Includes cancelled bills.
    public Page<Bill> listBills(UUID userId, int page, int size) {
        Objects.requireNonNull(userId, "User is required");
        return billRepository.findAllByUser_IdOrderByCreatedAtDescIdAsc(
                userId, ServiceRequests.page(page, size)
        );
    }

    // Due before today and still owed, oldest first.
    public Page<Bill> listOverdueBills(UUID userId, int page, int size) {
        Objects.requireNonNull(userId, "User is required");
        return billRepository.findOverdueBills(
                userId, LocalDate.now(clock), ServiceRequests.page(page, size)
        );
    }

    // The snapshot keeps the page consistent with its total.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<BillPayment> getPaymentHistory(UUID userId, UUID billId, int page, int size) {

        PageRequest request = ServiceRequests.page(page, size);

        // The query alone would return an empty page for a foreign bill.
        getBill(userId, billId);

        return billPaymentRepository.findPaymentHistory(userId, billId, request);
    }

    // ==========================================
    // AMOUNTS
    // ==========================================

    // What is owed today: payments dated in the future do not count yet.
    public BigDecimal getOutstandingAmount(UUID userId, UUID billId) {

        requireIdentifiers(userId, billId);

        return billRepository.findOutstandingAmount(userId, billId, LocalDate.now(clock))
                .orElseThrow(() -> new ResourceNotFoundException("Bill not found"));
    }

    // The most that can still be paid: confirmed payments of any date count,
    // as they do when a payment is registered.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public BigDecimal getPayableAmount(UUID userId, UUID billId) {

        Bill bill = getBill(userId, billId);

        return bill.isCancelled()
                ? BigDecimal.ZERO
                : bill.getTotalAmount().subtract(findPaidAmount(userId, billId));
    }

    private BigDecimal findPaidAmount(UUID userId, UUID billId) {
        return billPaymentRepository.findTotalConfirmedPaidAmount(userId, billId)
                .orElseThrow(() -> new ResourceNotFoundException("Bill not found"));
    }

    // ==========================================
    // OPTIMISTIC DETAILS UPDATE
    // ==========================================

    // Replaces all three values; a null description or dueDate clears it.
    @Transactional
    public Long updateDetails(
            UUID userId,
            UUID billId,
            String name,
            String description,
            LocalDate dueDate,
            Long expectedVersion
    ) {

        Objects.requireNonNull(expectedVersion, "Bill version is required");

        Bill bill = getBill(userId, billId);
        requireVersion(bill, expectedVersion);
        bill.updateDetails(name, description, dueDate);

        return billRepository.saveAndFlush(bill).getVersion();
    }

    // ==========================================
    // CHANGES THAT DEPEND ON PAYMENTS
    // ==========================================

    // Payments do not change the bill version, so a version check alone would
    // miss them. Taking their bill lock means each one finishes before the paid
    // amount is read or starts after this change is visible.
    //
    // Requesting the current total is a no-op for any expectedVersion.
    @FinancialOperation
    public Long changeTotalAmount(
            UUID userId,
            UUID billId,
            BigDecimal totalAmount,
            Long expectedVersion
    ) {

        BigDecimal newTotal = DomainValidation.positiveMoney(totalAmount);
        Bill bill = lockBill(userId, billId, expectedVersion);

        bill.requireActive();

        if (bill.getTotalAmount().compareTo(newTotal) == 0) {
            return bill.getVersion();
        }

        requireVersion(bill, expectedVersion);

        BigDecimal paidAmount = findPaidAmount(userId, billId);

        if (newTotal.compareTo(paidAmount) < 0) {
            throw new TotalBelowPaidException(newTotal, paidAmount);
        }

        bill.changeTotalAmount(newTotal);

        return billRepository.saveAndFlush(bill).getVersion();
    }

    // Final, and only for bills without confirmed payments: reverse those first.
    // Repeating it with the same reason is a no-op for any expectedVersion.
    @FinancialOperation
    public Long cancelBill(
            UUID userId,
            UUID billId,
            String reason,
            Long expectedVersion
    ) {

        String cancellationReason = Bill.normalizeReason(reason);
        Bill bill = lockBill(userId, billId, expectedVersion);

        if (bill.isCancelled()) {

            if (!cancellationReason.equals(bill.getCancellationReason())) {
                throw new CancelledBillException(
                        "Bill was already cancelled with a different reason"
                );
            }

            return bill.getVersion();
        }

        requireVersion(bill, expectedVersion);

        if (findPaidAmount(userId, billId).signum() > 0) {
            throw new ConfirmedPaymentsException();
        }

        bill.cancel(clock.instant(), cancellationReason);

        return billRepository.saveAndFlush(bill).getVersion();
    }

    private Bill lockBill(UUID userId, UUID billId, Long expectedVersion) {

        requireIdentifiers(userId, billId);
        Objects.requireNonNull(expectedVersion, "Bill version is required");

        lockManager.begin();

        return lockManager.lockBill(userId, billId);
    }

    private void requireVersion(Bill bill, Long expectedVersion) {
        if (!Objects.equals(bill.getVersion(), expectedVersion)) {
            throw new ObjectOptimisticLockingFailureException(Bill.class, bill.getId());
        }
    }

    private void requireIdentifiers(UUID userId, UUID billId) {
        Objects.requireNonNull(userId, "User is required");
        Objects.requireNonNull(billId, "Bill is required");
    }
}
