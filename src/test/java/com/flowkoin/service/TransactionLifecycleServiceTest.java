package com.flowkoin.service;

import com.flowkoin.exception.BillOverpaymentException;
import com.flowkoin.exception.InsufficientFundsException;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TransactionLifecycleServiceTest extends FinancialIntegrationTest {

    private Long confirm(UUID id) {
        return lifecycleService.confirmTransaction(userId, id).getVersion();
    }

    private Long cancel(UUID id, String reason) {
        return lifecycleService.cancelTransaction(userId, id, reason).getVersion();
    }

    private Long reverse(UUID id, String reason) {
        return lifecycleService.reverseTransaction(userId, id, reason).getVersion();
    }

    @Test
    void shouldConfirmPendingTransaction() {

        UUID id = expense(cash, "300", DATE, PENDING, null);
        Long version = confirm(id);

        Transaction transaction = load(id);
        assertEquals(CONFIRMED, transaction.getStatus());
        assertEquals(version, transaction.getVersion());
        assertNotNull(transaction.getConfirmedAt());
        assertBalance("700", cash);
    }

    @Test
    void shouldCancelPendingTransaction() {

        UUID id = expense(cash, "300", DATE, PENDING, null);
        cancel(id, "Order was cancelled");

        Transaction transaction = load(id);
        assertEquals(TransactionStatus.CANCELLED, transaction.getStatus());
        assertEquals("Order was cancelled", transaction.getCancellationReason());
        assertNotNull(transaction.getCancelledAt());
        assertNull(transaction.getConfirmedAt());
        assertBalance("1000", cash);
    }

    @Test
    void shouldReverseTransferOnBothAccounts() {

        UUID id = transactionService.registerTransfer(
                userId, bank, cash, new BigDecimal("400"), DATE, null).transaction().getId();
        reverse(id, "Wrong account");

        Transaction transaction = load(id);
        assertEquals("Wrong account", transaction.getReversalReason());
        assertNotNull(transaction.getReversedAt());
        assertNotNull(transaction.getConfirmedAt());
        assertMoney("400", transaction.getAmount());
        assertBalance("1000", bank);
        assertBalance("1000", cash);
    }

    @Test
    void shouldRejectForbiddenTransitions() {

        UUID pending = expense(cash, "1", DATE, PENDING, null);
        assertThrows(IllegalStateException.class, () -> reverse(pending, "x"));
        cancel(pending, "x");
        assertThrows(IllegalStateException.class, () -> confirm(pending));
        assertThrows(IllegalStateException.class, () -> reverse(pending, "x"));

        UUID confirmed = expense(cash, "1");
        assertThrows(IllegalStateException.class, () -> cancel(confirmed, "x"));
        reverse(confirmed, "x");
        assertThrows(IllegalStateException.class, () -> confirm(confirmed));
        assertThrows(IllegalStateException.class, () -> cancel(confirmed, "x"));
    }

    @Test
    void shouldTreatRepeatedTransitionAsNoOp() {

        UUID id = expense(cash, "300", DATE, PENDING, null);
        assertEquals(confirm(id), confirm(id));

        Long version = reverse(id, "Duplicate");
        var reversedAt = load(id).getReversedAt();

        assertEquals(version, reverse(id, " Duplicate "));
        assertEquals(reversedAt, load(id).getReversedAt());
        assertThrows(IllegalStateException.class, () -> reverse(id, "Another reason"));

        UUID cancelled = expense(cash, "1", DATE, PENDING, null);
        assertEquals(cancel(cancelled, "x"), cancel(cancelled, "x"));
        assertThrows(IllegalStateException.class, () -> cancel(cancelled, "y"));
    }

    @Test
    void shouldHideForeignTransactions() {
        UUID id = expense(cash, "1", DATE, PENDING, null);
        assertThrows(NoSuchElementException.class, () -> lifecycleService.confirmTransaction(otherUserId, id));
        assertThrows(NoSuchElementException.class, () -> lifecycleService.cancelTransaction(otherUserId, id, "x"));
        assertThrows(NoSuchElementException.class, () -> lifecycleService.reverseTransaction(otherUserId, id, "x"));
        assertEquals(PENDING, load(id).getStatus());
    }

    @Test
    void shouldCheckFundsAndAccountOnConfirmation() {

        UUID id = expense(cash, "600", DATE, PENDING, null);
        UUID spent = expense(cash, "600");
        assertThrows(InsufficientFundsException.class, () -> confirm(id));

        reverse(spent, "Mistake");
        jdbcTemplate.update("UPDATE accounts SET is_active = FALSE WHERE id = ?", cash);
        assertThrows(IllegalStateException.class, () -> confirm(id));
        assertEquals(PENDING, load(id).getStatus());
    }

    @Test
    void shouldReverseEvenWhenBalanceBecomesNegativeOrAccountIsInactive() {

        UUID salary = income(cash, "500", DATE, CONFIRMED);
        expense(cash, "1500");
        jdbcTemplate.update("UPDATE accounts SET is_active = FALSE WHERE id = ?", cash);

        reverse(salary, "Never received");
        assertBalance("-500", cash);
    }

    // ==========================================
    // BILL PAYMENTS
    // ==========================================

    @Test
    void shouldRestoreOutstandingAmountWhenPaymentIsReversed() {

        UUID payment = payBill(bank, "500", null);
        assertOutstanding("0");

        reverse(transactionOf(payment), "Payment bounced");
        assertOutstanding("500");
        assertBalance("1000", bank);
        assertNotNull(payBill(bank, "500", null));
    }

    @Test
    void shouldNotOverpayBillWhenConfirmingLinkedPayment() {

        // The API only creates confirmed payments, but the schema allows this.
        UUID pending = expense(bank, "400", DATE, PENDING, null);
        jdbcTemplate.update("""
                INSERT INTO bill_payments (id, user_id, bill_id, transaction_id, currency)
                VALUES (?, ?, ?, ?, 'PEN')
                """, UUID.randomUUID(), userId, bill, pending);

        UUID other = transactionOf(payBill(cash, "200", null));
        assertThrows(BillOverpaymentException.class, () -> confirm(pending));

        reverse(other, "Mistake");
        confirm(pending);
        assertOutstanding("100");
    }

    @Test
    void shouldRollBackWithCallerTransaction() {

        UUID id = expense(cash, "300", DATE, PENDING, null);

        readCommitted().executeWithoutResult(status -> {
            confirm(id);
            status.setRollbackOnly();
        });

        assertEquals(PENDING, load(id).getStatus());
        assertNull(load(id).getConfirmedAt());
        assertBalance("1000", cash);
    }
}
