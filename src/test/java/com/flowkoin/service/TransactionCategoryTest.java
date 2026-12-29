package com.flowkoin.service;

import com.flowkoin.model.category.CategoryType;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.math.BigDecimal;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class TransactionCategoryTest extends FinancialIntegrationTest {

    private UUID food;

    @BeforeEach
    void createSecondCategory() {
        food = categoryService.createCategory(userId, "Food", CategoryType.EXPENSE).getId();
    }

    private Long change(UUID transaction, UUID category, Long version) {
        return transactionService.changeCategory(userId, transaction, category, version).getVersion();
    }

    private UUID categoryOf(UUID transaction) {
        return jdbcTemplate.queryForObject(
                "SELECT category_id FROM transactions WHERE id = ?", UUID.class, transaction);
    }

    private UUID categorized(TransactionStatus status) {
        return transactionService.registerExpense(
                userId, cash, expenseCategory, new BigDecimal("100"), DATE, "Lunch", status, "key-1").transaction().getId();
    }

    // ==========================================
    // ALLOWED CHANGES
    // ==========================================

    @Test
    void shouldChangeOnlyTheCategory() {

        UUID id = categorized(CONFIRMED);
        Transaction before = load(id);

        assertEquals(1L, change(id, food, 0L));

        Transaction after = load(id);
        assertEquals(food, categoryOf(id));
        assertEquals(before.getConfirmedAt(), after.getConfirmedAt());
        assertEquals(before.getTransactionDate(), after.getTransactionDate());
        assertEquals(before.getStatus(), after.getStatus());
        assertMoney("100", after.getAmount());
        assertBalance("900", cash);
    }

    @Test
    void shouldRemoveAndRestoreCategory() {
        UUID id = categorized(PENDING);
        Long removed = change(id, null, 0L);
        assertNull(categoryOf(id));
        change(id, food, removed);
        assertEquals(food, categoryOf(id));
    }

    @Test
    void shouldClassifyBillPayment() {
        UUID id = transactionOf(payBill(bank, "200", null));
        change(id, food, 0L);
        assertEquals(food, categoryOf(id));
        assertOutstanding("300");
        assertBalance("800", bank);
    }

    @Test
    void shouldAllowChangeOnInactiveAccount() {
        UUID id = categorized(CONFIRMED);
        accountService.deactivateAccount(userId, cash, 0L);
        change(id, food, 0L);
        assertEquals(food, categoryOf(id));
    }

    @Test
    void shouldKeepIdempotentRetryWorking() {
        UUID id = categorized(CONFIRMED);
        change(id, food, 0L);

        // The retry still sends the original category.
        assertEquals(id, categorized(CONFIRMED));
        assertEquals(food, categoryOf(id));
        assertTransactionCount(1);
    }

    @Test
    void shouldTreatCurrentCategoryAsNoOp() {
        UUID id = categorized(CONFIRMED);
        Long version = change(id, food, 0L);
        assertEquals(version, change(id, food, 0L));

        // Also when that category is no longer active.
        categoryService.deactivateCategory(userId, food, 0L);
        assertEquals(version, change(id, food, version));
    }

    // ==========================================
    // REJECTED CHANGES
    // ==========================================

    @Test
    void shouldRejectInvalidCategories() {

        UUID id = categorized(CONFIRMED);

        assertThrows(IllegalArgumentException.class, () -> change(id, incomeCategory, 0L));
        assertThrows(NoSuchElementException.class, () -> change(id, foreignCategory, 0L));
        assertThrows(NoSuchElementException.class, () -> change(id, UUID.randomUUID(), 0L));

        categoryService.deactivateCategory(userId, food, 0L);
        assertThrows(NoSuchElementException.class, () -> change(id, food, 0L));
        assertEquals(expenseCategory, categoryOf(id));
    }

    @Test
    void shouldRejectClosedTransactionsAndTransfers() {

        UUID reversed = categorized(CONFIRMED);
        Long reversedVersion = lifecycleService.reverseTransaction(userId, reversed, "Mistake").getVersion();
        assertThrows(IllegalStateException.class, () -> change(reversed, food, reversedVersion));

        UUID cancelled = expense(cash, "1", DATE, PENDING, null);
        Long cancelledVersion = lifecycleService.cancelTransaction(userId, cancelled, "Mistake").getVersion();
        assertThrows(IllegalStateException.class, () -> change(cancelled, food, cancelledVersion));

        UUID transfer = transactionService.registerTransfer(userId, cash, bank, BigDecimal.TEN, DATE, null).transaction().getId();
        assertThrows(IllegalArgumentException.class, () -> change(transfer, food, 0L));
    }

    @Test
    void shouldValidateVersionAndOwnership() {

        UUID id = categorized(CONFIRMED);

        assertThrows(ObjectOptimisticLockingFailureException.class, () -> change(id, food, 5L));
        assertThrows(NullPointerException.class, () -> change(id, food, null));
        assertThrows(NoSuchElementException.class, () -> change(UUID.randomUUID(), food, 0L));
        assertThrows(NoSuchElementException.class,
                () -> transactionService.changeCategory(otherUserId, id, foreignCategory, 0L));
        assertEquals(expenseCategory, categoryOf(id));
    }

    // ==========================================
    // CONCURRENCY
    // ==========================================

    @Test
    void shouldRejectSecondOfTwoSimultaneousChanges() throws Exception {
        UUID id = categorized(CONFIRMED);
        assertInstanceOf(ObjectOptimisticLockingFailureException.class,
                race(() -> change(id, food, 0L), () -> change(id, null, 0L)));
        assertEquals(food, categoryOf(id));
    }

    @Test
    void shouldNotChangeCategoryAfterConcurrentReversal() throws Exception {
        UUID id = categorized(CONFIRMED);
        assertInstanceOf(ObjectOptimisticLockingFailureException.class, race(
                () -> lifecycleService.reverseTransaction(userId, id, "Mistake"),
                () -> change(id, food, 0L)));
        assertEquals(expenseCategory, categoryOf(id));
        assertBalance("1000", cash);
    }

    @Test
    void shouldReverseAfterConcurrentCategoryChange() throws Exception {
        UUID id = categorized(CONFIRMED);
        assertEquals(2L, race(
                () -> change(id, food, 0L),
                () -> lifecycleService.reverseTransaction(userId, id, "Mistake").getVersion()));
        assertEquals(food, categoryOf(id));
        assertEquals(TransactionStatus.REVERSED, load(id).getStatus());
        assertBalance("1000", cash);
    }

    @Test
    void shouldConfirmAfterConcurrentCategoryChange() throws Exception {
        UUID id = categorized(PENDING);
        assertEquals(2L, race(
                () -> change(id, food, 0L),
                () -> lifecycleService.confirmTransaction(userId, id).getVersion()));
        assertEquals(food, categoryOf(id));
        assertBalance("900", cash);
    }

    @Test
    void shouldNotOverwriteConcurrentConfirmation() throws Exception {
        UUID id = categorized(PENDING);
        assertInstanceOf(ObjectOptimisticLockingFailureException.class, race(
                () -> lifecycleService.confirmTransaction(userId, id),
                () -> change(id, food, 0L)));
        assertEquals(CONFIRMED, load(id).getStatus());
        assertBalance("900", cash);
    }
}
