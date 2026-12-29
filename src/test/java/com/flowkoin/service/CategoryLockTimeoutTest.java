package com.flowkoin.service;

import com.flowkoin.model.transaction.TransactionStatus;
import org.junit.jupiter.api.Test;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.util.UUID;
import java.util.concurrent.Callable;

import static com.flowkoin.model.category.CategoryType.EXPENSE;
import static org.junit.jupiter.api.Assertions.*;

/** Every category write gives up when another transaction does not finish. */
@TestPropertySource(properties = "flowkoin.financial.lock-timeout=300ms")
class CategoryLockTimeoutTest extends FinancialIntegrationTest {

    // The name is not visible yet, so only the unique index can make them wait.
    @Test
    void shouldNotWaitForeverForUncommittedName() {

        Runnable creation = () -> categoryService.createCategory(userId, "Food", EXPENSE);

        assertGivesUp(creation, () -> categoryService.createCategory(userId, "food", EXPENSE));

        assertGivesUp(() -> categoryService.createCategory(userId, "Meals", EXPENSE),
                () -> categoryService.renameCategory(userId, expenseCategory, "MEALS", 0L));
        assertUnchanged();
    }

    @Test
    void shouldNotWaitForeverToRenameDuringExpense() {
        assertGivesUp(
                () -> transactionService.registerExpense(
                        userId, cash, expenseCategory, BigDecimal.TEN, DATE,
                        null, TransactionStatus.CONFIRMED, null).transaction().getId(),
                () -> categoryService.renameCategory(userId, expenseCategory, "Renamed", 0L));
        assertUnchanged();
    }

    @Test
    void shouldNotWaitForeverToChangeActivation() {

        assertGivesUp(this::lockCategory,
                () -> categoryService.deactivateCategory(userId, expenseCategory, 0L));
        assertUnchanged();

        categoryService.deactivateCategory(userId, expenseCategory, 0L);
        assertGivesUp(this::lockCategory,
                () -> categoryService.reactivateCategory(userId, expenseCategory, 1L));
        assertFalse(categoryService.getCategory(userId, expenseCategory).isActive());
    }

    @Test
    void shouldNotWaitForeverToRecategorizeTransaction() {

        UUID id = expense(cash, "10");

        assertGivesUp(
                () -> jdbcTemplate.queryForList(
                        "SELECT id FROM transactions WHERE id = ? FOR UPDATE", UUID.class, id),
                () -> transactionService.changeCategory(userId, id, expenseCategory, 0L));
        assertEquals(0L, load(id).getVersion());
        assertEquals(1L, transactionService
                .changeCategory(userId, id, expenseCategory, 0L).getVersion());
    }

    private void lockCategory() {
        jdbcTemplate.queryForList(
                "SELECT id FROM categories WHERE id = ? FOR UPDATE", UUID.class, expenseCategory);
    }

    private void assertGivesUp(Runnable first, Callable<?> second) {
        assertInstanceOf(PessimisticLockingFailureException.class, whileOpen(first, second));
    }

    private void assertUnchanged() {
        assertEquals("EXPENSE",
                categoryService.getCategory(userId, expenseCategory).getName());
        assertEquals(0L, categoryService.getCategory(userId, expenseCategory).getVersion());
    }
}
