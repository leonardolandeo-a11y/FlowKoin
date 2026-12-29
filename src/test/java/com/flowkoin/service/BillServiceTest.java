package com.flowkoin.service;

import com.flowkoin.exception.BillOverpaymentException;
import com.flowkoin.exception.TotalBelowPaidException;
import com.flowkoin.model.billing.Bill;
import com.flowkoin.model.billing.BillPayment;
import com.flowkoin.repository.BillPaymentRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The fixture bill has a total of 500, is due on DATE and starts at version 0. */
class BillServiceTest extends FinancialIntegrationTest {

    private Long changeTotal(String total, Long version) {
        return billService.changeTotalAmount(userId, bill, new BigDecimal(total), version).getVersion();
    }

    @Autowired
    private BillPaymentRepository payments;

    @Autowired
    private FinancialLockManager locks;

    private Long cancel(String reason, Long version) {
        return billService.cancelBill(userId, bill, reason, version).getVersion();
    }

    private UUID create(String total, String currency, LocalDate dueDate) {
        return billService.createBill(userId, " Rent ", null, new BigDecimal(total), currency, dueDate).getId();
    }

    private BillService on(LocalDate day) {
        ZoneId lima = ZoneId.of("America/Lima");
        return new BillService(billRepository, payments, userRepository, locks,
                Clock.fixed(day.atTime(21, 0).atZone(lima).toInstant(), lima));
    }

    private List<UUID> overdueOn(LocalDate day) {
        return on(day).listOverdueBills(userId, 0, 10).map(Bill::getId).getContent();
    }

    // ==========================================
    // CREATION AND QUERIES
    // ==========================================

    @Test
    void shouldCreateBill() {
        Bill created = billService.getBill(userId, create("99.90", "USD", null));
        assertEquals("Rent", created.getName());
        assertEquals("USD", created.getCurrency());
        assertMoney("99.90", created.getTotalAmount());
        assertNull(created.getDueDate());
        assertFalse(created.isCancelled());
    }

    @Test
    void shouldValidateCreation() {

        assertThrows(IllegalArgumentException.class, () -> create("0", "PEN", null));
        assertThrows(ArithmeticException.class, () -> create("0.00001", "PEN", null));
        assertThrows(IllegalArgumentException.class, () -> create("1", "XXXX", null));
        assertThrows(NoSuchElementException.class, () -> billService.createBill(
                UUID.randomUUID(), "x", null, BigDecimal.ONE, "PEN", null));

        jdbcTemplate.update("UPDATE users SET active = FALSE WHERE id = ?", userId);
        assertThrows(IllegalStateException.class, () -> create("1", "PEN", null));
        assertEquals(1, billService.listBills(userId, 0, 10).getTotalElements());
    }

    @Test
    void shouldListOwnBillsInPages() {

        UUID second = create("1", "PEN", null);
        UUID third = create("1", "PEN", null);

        assertEquals(List.of(third, second),
                billService.listBills(userId, 0, 2).map(Bill::getId).getContent());
        assertEquals(List.of(bill), billService.listBills(userId, 1, 2).map(Bill::getId).getContent());
        assertEquals(0, billService.listBills(otherUserId, 0, 2).getTotalElements());

        assertThrows(IllegalArgumentException.class, () -> billService.listBills(userId, -1, 2));
        assertThrows(IllegalArgumentException.class, () -> billService.listOverdueBills(userId, 0, 101));
        assertThrows(IllegalArgumentException.class, () -> billService.getPaymentHistory(userId, bill, 0, 0));
    }

    @Test
    void shouldNotRevealForeignBills() {
        for (Executable operation : List.<Executable>of(
                () -> billService.getBill(otherUserId, bill),
                () -> billService.getOutstandingAmount(otherUserId, bill),
                () -> billService.getPayableAmount(otherUserId, bill),
                () -> billService.getPaymentHistory(otherUserId, bill, 0, 10),
                () -> billService.updateDetails(otherUserId, bill, "x", null, null, 0L),
                () -> billService.changeTotalAmount(otherUserId, bill, BigDecimal.ONE, 0L),
                () -> billService.cancelBill(otherUserId, bill, "x", 0L),
                () -> billService.getBill(userId, UUID.randomUUID())
        )) {
            assertEquals("Bill not found",
                    assertThrows(NoSuchElementException.class, operation).getMessage());
        }
    }

    // ==========================================
    // AMOUNTS AND DUE DATES
    // ==========================================

    @Test
    void shouldSeparateOwedFromPayableAmount() {

        LocalDate future = LocalDate.now().plusYears(1);
        billPaymentService.registerPayment(userId, bill, bank, new BigDecimal("200"), future);

        assertMoney("500", billService.getOutstandingAmount(userId, bill));
        assertMoney("300", billService.getPayableAmount(userId, bill));
        assertThrows(BillOverpaymentException.class, () -> payBill(cash, "301", null));
        assertNotNull(payBill(cash, "300", null));
        assertMoney("0", billService.getPayableAmount(userId, bill));
    }

    // Nothing runs on the payment date: only the reading of the calendar changes.
    @Test
    void shouldCountPaymentAsPaidFromItsDate() {

        LocalDate day = LocalDate.of(2030, 1, 10);
        UUID payment = billPaymentService
                .registerPayment(userId, bill, bank, new BigDecimal("200"), day).payment().getId();

        assertAmounts("500", "300", on(day.minusDays(1)).getAmounts(userId, bill));
        assertAmounts("300", "300", on(day).getAmounts(userId, bill));
        assertEquals(day, on(day).getAmounts(userId, bill).date());

        lifecycleService.reverseTransaction(userId, transactionOf(payment), "Bounced");
        assertAmounts("500", "500", on(day).getAmounts(userId, bill));
        cancel("Mistake", 0L);
        assertAmounts("0", "0", on(day).getAmounts(userId, bill));
    }

    private void assertAmounts(String outstanding, String payable, BillAmounts amounts) {
        assertMoney(outstanding, amounts.outstanding());
        assertMoney(payable, amounts.payable());
    }

    @Test
    void shouldTakeTimesFromTheClock() {
        readCommitted().executeWithoutResult(status -> {
            LocalDate day = LocalDate.of(2030, 1, 10);
            Bill created = on(day).createBill(userId, "Clock", null, BigDecimal.TEN, "PEN", null);
            assertEquals(day.atTime(21, 0).atZone(ZoneId.of("America/Lima")).toInstant(), created.getCreatedAt());
        });
    }

    // Read outside a transaction, as a controller does.
    @Test
    void shouldLoadPaymentWithItsTransaction() {

        UUID payment = payBill(bank, "200", "key-1");
        BillPayment replayed = billPaymentService.registerPayment(
                userId, bill, bank, new BigDecimal("200"), DATE, "key-1").payment();

        for (BillPayment loaded : List.of(billService.getPayment(userId, bill, payment), replayed,
                billService.getPaymentHistory(userId, bill, 0, 10).getContent().getFirst())) {
            assertEquals(payment, loaded.getId());
            assertEquals(bill, loaded.getBill().getId());
            assertMoney("200", loaded.getTransaction().getAmount());
            assertEquals(bank, loaded.getTransaction().getAccount().getId());
        }
    }

    @Test
    void shouldFindPaymentOnlyInItsBill() {
        UUID payment = payBill(bank, "200", null);
        UUID other = create("500", "PEN", null);
        assertThrows(NoSuchElementException.class, () -> billService.getPayment(userId, other, payment));
        assertThrows(NoSuchElementException.class,
                () -> billService.getPayment(UUID.randomUUID(), bill, payment));
    }

    @Test
    void shouldFollowPaymentReversal() {

        UUID payment = payBill(bank, "200", null);
        assertMoney("300", billService.getPayableAmount(userId, bill));

        lifecycleService.reverseTransaction(userId, transactionOf(payment), "Bounced");
        assertMoney("500", billService.getPayableAmount(userId, bill));

        // The reversed payment stays in the history.
        assertEquals(List.of(payment), billService.getPaymentHistory(userId, bill, 0, 10)
                .map(BillPayment::getId).getContent());
    }

    @Test
    void shouldBeOverdueFromTheDayAfterTheDueDate() {

        create("1", "PEN", null);
        assertEquals(List.of(), overdueOn(DATE));
        assertEquals(List.of(bill), overdueOn(DATE.plusDays(1)));

        payBill(bank, "499", null);
        assertEquals(List.of(bill), overdueOn(DATE.plusDays(1)));
        payBill(bank, "1", null);
        assertEquals(List.of(), overdueOn(DATE.plusDays(1)));
    }

    // ==========================================
    // CHANGES
    // ==========================================

    @Test
    void shouldUpdateDetails() {

        Long version = billService.updateDetails(userId, bill, "Rent", "March", DATE.plusDays(3), 0L).getVersion();

        Bill updated = billService.getBill(userId, bill);
        assertEquals("Rent", updated.getName());
        assertEquals("March", updated.getDescription());
        assertEquals(DATE.plusDays(3), updated.getDueDate());
        assertEquals(version, updated.getVersion());

        assertThrows(ObjectOptimisticLockingFailureException.class,
                () -> billService.updateDetails(userId, bill, "Other", null, null, 0L));
        assertThrows(IllegalArgumentException.class,
                () -> billService.updateDetails(userId, bill, " ", null, null, version));
        assertEquals("Rent", billService.getBill(userId, bill).getName());
    }

    @Test
    void shouldNeverWriteCurrencyOrOwner() {

        // Bypasses the entity API to prove that the mapping ignores the change.
        readCommitted().executeWithoutResult(status -> {
            Bill managed = billRepository.findById(bill).orElseThrow();
            ReflectionTestUtils.setField(managed, "currency", "USD");
            ReflectionTestUtils.setField(managed, "user", userRepository.findById(otherUserId).orElseThrow());
            managed.updateDetails("Renamed", null, null);
        });

        Bill updated = billService.getBill(userId, bill);
        assertEquals("Renamed", updated.getName());
        assertEquals("PEN", updated.getCurrency());
    }

    @Test
    void shouldKeepTotalAtOrAbovePaidAmount() {

        payBill(bank, "200", null);

        assertThrows(TotalBelowPaidException.class, () -> changeTotal("199.9999", 0L));
        assertThrows(IllegalArgumentException.class, () -> changeTotal("0", 0L));
        assertThrows(ObjectOptimisticLockingFailureException.class, () -> changeTotal("300", 7L));

        Long version = changeTotal("200", 0L);
        assertMoney("0", billService.getPayableAmount(userId, bill));

        // A retry still holds the old version.
        assertEquals(version, changeTotal("200.00", 0L));

        changeTotal("250", version);
        assertMoney("50", billService.getPayableAmount(userId, bill));
    }

    // ==========================================
    // CANCELLATION
    // ==========================================

    @Test
    void shouldCancelUnpaidBill() {

        Long version = cancel(" Duplicate ", 0L);

        Bill cancelled = billService.getBill(userId, bill);
        assertNotNull(cancelled.getCancelledAt());
        assertEquals("Duplicate", cancelled.getCancellationReason());
        assertMoney("0", billService.getOutstandingAmount(userId, bill));
        assertMoney("0", billService.getPayableAmount(userId, bill));
        assertEquals(List.of(), overdueOn(DATE.plusDays(1)));
        assertEquals(1, billService.listBills(userId, 0, 10).getTotalElements());

        assertEquals(version, cancel("Duplicate", 0L));
        assertThrows(IllegalStateException.class, () -> cancel("Another reason", version));
        assertThrows(IllegalStateException.class, () -> payBill(bank, "1", null));
        assertThrows(IllegalStateException.class, () -> changeTotal("1", version));
        assertThrows(IllegalStateException.class,
                () -> billService.updateDetails(userId, bill, "x", null, null, version));
        assertTransactionCount(0);
    }

    @Test
    void shouldRequireReversalBeforeCancelling() {

        UUID payment = payBill(bank, "200", "key-1");
        assertThrows(IllegalStateException.class, () -> cancel("Mistake", 0L));

        lifecycleService.reverseTransaction(userId, transactionOf(payment), "Mistake");
        cancel("Mistake", 0L);

        // A late retry of the payment still finds the original.
        assertEquals(payment, payBill(bank, "200", "key-1"));
        assertBalance("1000", bank);
    }

    @Test
    void shouldValidateCancellation() {
        assertThrows(IllegalArgumentException.class, () -> cancel(" ", 0L));
        assertThrows(NullPointerException.class, () -> cancel("x", null));
        assertThrows(ObjectOptimisticLockingFailureException.class, () -> cancel("x", 7L));
        assertFalse(billService.getBill(userId, bill).isCancelled());
    }

    @Test
    void shouldNotConfirmPendingPaymentOfCancelledBill() {

        // The API only creates confirmed payments, but the schema allows this.
        UUID pending = expense(bank, "100", DATE, PENDING, null);
        jdbcTemplate.update("""
                INSERT INTO bill_payments (id, user_id, bill_id, transaction_id, currency)
                VALUES (?, ?, ?, ?, 'PEN')
                """, UUID.randomUUID(), userId, bill, pending);
        cancel("Mistake", 0L);

        assertThrows(IllegalStateException.class,
                () -> lifecycleService.confirmTransaction(userId, pending));
        assertEquals(PENDING, load(pending).getStatus());
    }
}
