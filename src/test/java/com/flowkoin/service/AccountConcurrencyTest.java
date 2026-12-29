package com.flowkoin.service;

import com.flowkoin.exception.PendingTransactionsException;
import com.flowkoin.model.account.Account;
import com.flowkoin.model.transaction.Transaction;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.math.BigDecimal;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Each race runs in both orders; race() proves the second operation waited. */
class AccountConcurrencyTest extends FinancialIntegrationTest {

    // Fixtures are new, so every account is at version 0.
    private Long deactivate(UUID account) {
        return accountService.deactivateAccount(userId, account, 0L).getVersion();
    }

    private UUID transferToBank() {
        return transactionService.registerTransfer(userId, cash, bank, BigDecimal.TEN, DATE, null).transaction().getId();
    }

    private boolean isActive(UUID account) {
        return accountService.getAccount(userId, account).isActive();
    }

    // ==========================================
    // DEACTIVATION AGAINST A TRANSFER
    // ==========================================

    @Test
    void shouldDeactivateAfterConcurrentTransfer() throws Exception {
        assertInstanceOf(Long.class, race(this::transferToBank, () -> deactivate(bank)));
        assertFalse(isActive(bank));
        assertBalance("1010", bank);
    }

    @Test
    void shouldRejectTransferAfterConcurrentDeactivation() throws Exception {
        assertInstanceOf(IllegalStateException.class, race(() -> deactivate(bank), this::transferToBank));
        assertBalance("1000", bank);
        assertBalance("1000", cash);
        assertTransactionCount(0);
    }

    @Test
    void shouldAcceptTransferWhenDeactivationRollsBack() throws Exception {
        assertInstanceOf(UUID.class, race(() -> deactivate(bank), false, this::transferToBank));
        assertTrue(isActive(bank));
        assertBalance("1010", bank);
    }

    // ==========================================
    // DEACTIVATION AGAINST A BILL PAYMENT
    // ==========================================

    @Test
    void shouldDeactivateAfterConcurrentPayment() throws Exception {
        assertInstanceOf(Long.class, race(() -> payBill(bank, "100", null), () -> deactivate(bank)));
        assertFalse(isActive(bank));
        assertOutstanding("400");
    }

    @Test
    void shouldRejectPaymentAfterConcurrentDeactivation() throws Exception {
        assertInstanceOf(IllegalStateException.class,
                race(() -> deactivate(bank), () -> payBill(bank, "100", null)));
        assertOutstanding("500");
        assertTransactionCount(0);
    }

    // ==========================================
    // DEACTIVATION AGAINST PENDING TRANSACTIONS
    // ==========================================

    @Test
    void shouldDeactivateAfterConcurrentConfirmation() throws Exception {

        UUID id = expense(cash, "100", DATE, PENDING, null);

        // The pending check must see what was committed during the wait.
        assertInstanceOf(Long.class, race(
                () -> lifecycleService.confirmTransaction(userId, id), () -> deactivate(cash)));
        assertFalse(isActive(cash));
        assertBalance("900", cash);
    }

    @Test
    void shouldConfirmAfterConcurrentRejectedDeactivation() throws Exception {

        UUID id = expense(cash, "100", DATE, PENDING, null);

        // The rejected attempt rolls back, but holds the lock until then.
        Object confirmed = race(
                () -> readCommitted().executeWithoutResult(status ->
                        assertInstanceOf(PendingTransactionsException.class, outcome(() -> deactivate(cash)))),
                false,
                () -> lifecycleService.confirmTransaction(userId, id)
        );

        assertInstanceOf(Transaction.class, confirmed);
        assertTrue(isActive(cash));
        assertEquals(CONFIRMED, load(id).getStatus());
    }

    @Test
    void shouldSeePendingTransactionRegisteredDuringTheWait() throws Exception {
        assertInstanceOf(PendingTransactionsException.class,
                race(() -> expense(cash, "100", DATE, PENDING, null), () -> deactivate(cash)));
        assertTrue(isActive(cash));
    }

    // ==========================================
    // SIMULTANEOUS ACCOUNT CHANGES
    // ==========================================

    @Test
    void shouldRejectSecondOfTwoSimultaneousUpdates() throws Exception {

        Object second = race(
                () -> accountService.updateDetails(userId, cash, "First", null, 0L),
                () -> accountService.updateDetails(userId, cash, "Second", null, 0L)
        );

        assertInstanceOf(ObjectOptimisticLockingFailureException.class, second);
        assertEquals("First", accountService.getAccount(userId, cash).getName());
    }

    // The movement does not change the account version, so waiting is enough.
    @Test
    void shouldUpdateAfterConcurrentTransfer() throws Exception {
        assertInstanceOf(Account.class, race(
                this::transferToBank,
                () -> accountService.updateDetails(userId, cash, "Renamed", null, 0L)));
        assertEquals("Renamed", accountService.getAccount(userId, cash).getName());
        assertBalance("990", cash);
    }

    @Test
    void shouldRejectUpdateAfterConcurrentDeactivation() throws Exception {

        assertInstanceOf(ObjectOptimisticLockingFailureException.class, race(
                () -> deactivate(cash),
                () -> accountService.updateDetails(userId, cash, "Late", null, 0L)));

        Account account = accountService.getAccount(userId, cash);
        assertFalse(account.isActive());
        assertEquals("CASH", account.getName());
    }

    @Test
    void shouldRejectDeactivationAfterConcurrentUpdate() throws Exception {
        assertInstanceOf(ObjectOptimisticLockingFailureException.class, race(
                () -> accountService.updateDetails(userId, cash, "First", null, 0L),
                () -> deactivate(cash)));
        assertTrue(isActive(cash));
    }

    @Test
    void shouldDeactivateOnce() throws Exception {
        assertEquals(1L, race(() -> deactivate(cash), () -> deactivate(cash)));
    }
}
