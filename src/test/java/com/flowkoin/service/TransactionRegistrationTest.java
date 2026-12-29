package com.flowkoin.service;

import com.flowkoin.exception.InsufficientFundsException;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionStatus;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TransactionRegistrationTest extends FinancialIntegrationTest {

    private UUID categorized(UUID owner, UUID account, UUID category) {
        return transactionService.registerExpense(
                owner, account, category, BigDecimal.TEN, DATE, null, CONFIRMED, null).transaction().getId();
    }

    // ==========================================
    // REGISTRATION
    // ==========================================

    @Test
    void shouldApplyConfirmedMovementsToBalance() {
        income(cash, "200", DATE, CONFIRMED);
        expense(cash, "50.25");
        assertBalance("1149.75", cash);
    }

    @Test
    void shouldNotApplyPendingMovements() {
        UUID id = expense(cash, "5000", DATE, PENDING, null);
        income(cash, "200", DATE, PENDING);

        assertBalance("1000", cash);
        assertNull(load(id).getConfirmedAt());
    }

    @Test
    void shouldRejectTerminalInitialStatus() {
        assertThrows(IllegalArgumentException.class,
                () -> expense(cash, "1", DATE, TransactionStatus.CANCELLED, null));
        assertThrows(IllegalArgumentException.class,
                () -> expense(cash, "1", DATE, TransactionStatus.REVERSED, null));
        assertTransactionCount(0);
    }

    @Test
    void shouldValidateOwnership() {
        assertThrows(NoSuchElementException.class, () -> expense(foreignAccount, "1"));
        assertThrows(NoSuchElementException.class, () -> categorized(userId, cash, foreignCategory));
        assertThrows(NoSuchElementException.class, () -> categorized(otherUserId, cash, null));
        assertTransactionCount(0);
    }

    @Test
    void shouldValidateCategory() {
        assertNotNull(categorized(userId, cash, expenseCategory));
        assertThrows(IllegalArgumentException.class, () -> categorized(userId, cash, incomeCategory));

        jdbcTemplate.update("UPDATE categories SET is_active = FALSE WHERE id = ?", expenseCategory);
        assertThrows(NoSuchElementException.class, () -> categorized(userId, cash, expenseCategory));
        assertTransactionCount(1);
    }

    @Test
    void shouldRejectInactiveAccount() {
        jdbcTemplate.update("UPDATE accounts SET is_active = FALSE WHERE id = ?", cash);
        assertThrows(IllegalStateException.class, () -> expense(cash, "1"));
        assertThrows(IllegalStateException.class, () -> income(cash, "1", DATE, CONFIRMED));
    }

    @Test
    void shouldRejectInvalidAmounts() {
        assertThrows(IllegalArgumentException.class, () -> expense(cash, "0"));
        assertThrows(IllegalArgumentException.class, () -> expense(cash, "-1"));
        assertThrows(ArithmeticException.class, () -> expense(cash, "0.00001"));
    }

    @Test
    void shouldRejectIncompatibleCallerTransaction() {

        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        assertThrows(IllegalStateException.class,
                () -> template.executeWithoutResult(status -> expense(cash, "1")));

        TransactionTemplate readOnly = readCommitted();
        readOnly.setReadOnly(true);
        assertThrows(IllegalStateException.class,
                () -> readOnly.executeWithoutResult(status -> expense(cash, "1")));
        assertTransactionCount(0);
    }

    // ==========================================
    // SPENDING POLICY
    // ==========================================

    @Test
    void shouldAllowSpendingExactlyTheBalance() {
        expense(cash, "1000");
        assertBalance("0", cash);
        assertThrows(InsufficientFundsException.class, () -> expense(cash, "0.0001"));
    }

    @Test
    void shouldLimitTransfersAndBillPayments() {

        assertThrows(InsufficientFundsException.class, () -> transactionService.registerTransfer(
                userId, bank, cash, new BigDecimal("1000.01"), DATE, null));

        expense(bank, "800");
        assertThrows(InsufficientFundsException.class, () -> payBill(bank, "300", null));

        assertBalance("1000", cash);
        assertOutstanding("500");
        assertTransactionCount(1);
    }

    @Test
    void shouldAllowNegativeCreditCardBalance() {
        expense(card, "300");
        payBill(card, "500", null);
        assertBalance("-800", card);
    }

    @Test
    void shouldCheckBackdatedSpendingAgainstLaterBalances() {

        // 1000 on the 5th, 100 from the 10th, 1100 from the 20th.
        expense(cash, "900", DATE.plusDays(5), CONFIRMED, null);
        income(cash, "1000", DATE.plusDays(15), CONFIRMED);

        assertThrows(InsufficientFundsException.class, () -> expense(cash, "101"));
        expense(cash, "1100", DATE.plusDays(15), CONFIRMED, null);
        assertBalance("0", cash);
    }

    @Test
    void shouldNotFundSpendingWithLaterIncome() {
        income(cash, "500", DATE.plusDays(1), CONFIRMED);

        assertThrows(InsufficientFundsException.class, () -> expense(cash, "1001"));
        assertNotNull(expense(cash, "1500", DATE.plusDays(1), CONFIRMED, null));
    }

    @Test
    void shouldNetMovementsOfTheSameDay() {
        income(cash, "500", DATE, CONFIRMED);
        assertNotNull(expense(cash, "1500"));
    }

    // ==========================================
    // IMMUTABILITY
    // ==========================================

    @Test
    void shouldNotWriteFinancialColumnsAfterInsert() {

        UUID id = expense(cash, "10");

        // Bypasses the entity API to prove the mapping itself ignores the change.
        readCommitted().executeWithoutResult(status -> {
            Transaction transaction = load(id);
            ReflectionTestUtils.setField(
                    transaction, "amount", new BigDecimal("999.0000"));
            transaction.reverse(Instant.now(), "Test");
        });

        assertEquals(TransactionStatus.REVERSED, load(id).getStatus());
        assertMoney("10", load(id).getAmount());
    }
}
