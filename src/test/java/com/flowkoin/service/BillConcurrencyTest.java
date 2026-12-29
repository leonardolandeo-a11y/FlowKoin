package com.flowkoin.service;

import com.flowkoin.exception.BillOverpaymentException;
import com.flowkoin.exception.ConfirmedPaymentsException;
import com.flowkoin.exception.TotalBelowPaidException;
import com.flowkoin.model.transaction.Transaction;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Each race runs in both orders; race() proves the second operation waited. */
class BillConcurrencyTest extends FinancialIntegrationTest {

    private Long changeTotal(String total) {
        return billService.changeTotalAmount(userId, bill, new BigDecimal(total), 0L).getVersion();
    }

    private Long cancel() {
        return billService.cancelBill(userId, bill, "Mistake", 0L).getVersion();
    }

    private Long rename(String name) {
        return billService.updateDetails(userId, bill, name, null, DATE, 0L).getVersion();
    }

    private boolean isCancelled() {
        return billService.getBill(userId, bill).isCancelled();
    }

    // ==========================================
    // TOTAL AGAINST A PAYMENT
    // ==========================================

    @Test
    void shouldNotLowerTotalBelowConcurrentPayment() throws Exception {
        assertInstanceOf(TotalBelowPaidException.class,
                race(() -> payBill(bank, "300", null), () -> changeTotal("100")));
        assertOutstanding("200");
    }

    @Test
    void shouldCheckPaymentAgainstConcurrentlyLoweredTotal() throws Exception {
        assertInstanceOf(BillOverpaymentException.class,
                race(() -> changeTotal("100"), () -> payBill(bank, "300", null)));
        assertOutstanding("100");
        assertBalance("1000", bank);
    }

    // ==========================================
    // CANCELLATION AGAINST A PAYMENT
    // ==========================================

    @Test
    void shouldNotCancelBillWithConcurrentPayment() throws Exception {
        assertInstanceOf(ConfirmedPaymentsException.class,
                race(() -> payBill(bank, "300", null), this::cancel));
        assertFalse(isCancelled());
    }

    @Test
    void shouldRejectPaymentAfterConcurrentCancellation() throws Exception {
        assertInstanceOf(IllegalStateException.class,
                race(this::cancel, () -> payBill(bank, "300", null)));
        assertTrue(isCancelled());
        assertTransactionCount(0);
    }

    // ==========================================
    // CANCELLATION AGAINST A REVERSAL
    // ==========================================

    @Test
    void shouldCancelAfterConcurrentReversal() throws Exception {
        UUID paid = transactionOf(payBill(bank, "300", null));
        assertInstanceOf(Long.class, race(
                () -> lifecycleService.reverseTransaction(userId, paid, "Mistake"), this::cancel));
        assertTrue(isCancelled());
        assertBalance("1000", bank);
    }

    @Test
    void shouldReverseAfterConcurrentRejectedCancellation() throws Exception {

        UUID paid = transactionOf(payBill(bank, "300", null));

        // The rejected attempt rolls back, but holds the lock until then.
        assertInstanceOf(Transaction.class, race(
                () -> assertInstanceOf(IllegalStateException.class, outcome(this::cancel)),
                false,
                () -> lifecycleService.reverseTransaction(userId, paid, "Mistake")));
        assertFalse(isCancelled());
        assertOutstanding("500");
    }

    // ==========================================
    // SIMULTANEOUS EDITS
    // ==========================================

    @Test
    void shouldRejectSecondOfTwoSimultaneousEdits() throws Exception {
        assertInstanceOf(ObjectOptimisticLockingFailureException.class,
                race(() -> rename("First"), () -> rename("Second")));
        assertInstanceOf(ObjectOptimisticLockingFailureException.class, outcome(() -> changeTotal("600")));
        assertEquals("First", billService.getBill(userId, bill).getName());
    }

    @Test
    void shouldNotOverwriteConcurrentTotalChange() throws Exception {
        assertInstanceOf(ObjectOptimisticLockingFailureException.class,
                race(() -> changeTotal("600"), () -> rename("Late")));
        assertOutstanding("600");
    }

    @Test
    void shouldEditDetailsAfterConcurrentPayment() throws Exception {
        assertInstanceOf(Long.class, race(() -> payBill(bank, "300", null), () -> rename("Renamed")));
        assertOutstanding("200");
    }
}
