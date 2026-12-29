package com.flowkoin.service;

import com.flowkoin.exception.DuplicateCategoryException;
import com.flowkoin.model.category.Category;
import com.flowkoin.model.category.CategoryType;
import com.flowkoin.model.transaction.TransactionStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

import static com.flowkoin.model.category.CategoryType.EXPENSE;
import static com.flowkoin.model.category.CategoryType.INCOME;
import static org.junit.jupiter.api.Assertions.*;

class CategoryServiceTest extends FinancialIntegrationTest {

    private UUID create(String name, CategoryType type) {
        return categoryService.createCategory(userId, name, type).getId();
    }

    private Category get(UUID id) {
        return categoryService.getCategory(userId, id);
    }

    private UUID spendOn(UUID category, TransactionStatus status, String key) {
        return transactionService.registerExpense(
                userId, cash, category, BigDecimal.TEN, DATE, null, status, key).transaction().getId();
    }

    private UUID categoryOf(UUID transaction) {
        return jdbcTemplate.queryForObject(
                "SELECT category_id FROM transactions WHERE id = ?", UUID.class, transaction);
    }

    // ==========================================
    // CREATION AND QUERIES
    // ==========================================

    @Test
    void shouldCreateCategory() {
        Category category = get(create("  Food ", EXPENSE));
        assertEquals("Food", category.getName());
        assertEquals(EXPENSE, category.getType());
        assertTrue(category.isActive());
    }

    @Test
    void shouldValidateCreation() {

        assertThrows(IllegalArgumentException.class, () -> create(" ", EXPENSE));
        assertThrows(IllegalArgumentException.class, () -> create("x".repeat(101), EXPENSE));
        assertThrows(NullPointerException.class, () -> create("Food", null));
        assertThrows(NoSuchElementException.class,
                () -> categoryService.createCategory(UUID.randomUUID(), "Food", EXPENSE));

        jdbcTemplate.update("UPDATE users SET active = FALSE WHERE id = ?", userId);
        assertThrows(IllegalStateException.class, () -> create("Food", EXPENSE));
        assertEquals(2, categoryService.listCategories(userId, null, true).size());
    }

    @Test
    void shouldRejectDuplicateNamesIgnoringCase() {

        UUID food = create("Food", EXPENSE);
        assertThrows(DuplicateCategoryException.class, () -> create("Food", EXPENSE));
        assertThrows(DuplicateCategoryException.class, () -> create("fOOD", EXPENSE));

        // An inactive category keeps its name.
        categoryService.deactivateCategory(userId, food, 0L);
        assertThrows(DuplicateCategoryException.class, () -> create("food", EXPENSE));

        assertNotNull(create("food", INCOME));
        assertNotNull(categoryService.createCategory(otherUserId, "food", EXPENSE));
    }

    @Test
    void shouldListOwnCategoriesByName() {

        UUID travel = create("Travel", EXPENSE);
        UUID food = create("Food", EXPENSE);
        categoryService.deactivateCategory(userId, travel, 0L);

        // The fixtures are named EXPENSE and INCOME.
        assertEquals(List.of("EXPENSE", "Food", "INCOME", "Travel"),
                categoryService.listCategories(userId, null, true).stream().map(Category::getName).toList());
        assertEquals(List.of(expenseCategory, food),
                categoryService.listCategories(userId, EXPENSE, false).stream().map(Category::getId).toList());
    }

    @Test
    void shouldNotRevealForeignCategories() {
        for (UUID id : List.of(foreignCategory, UUID.randomUUID())) {
            for (Executable operation : List.<Executable>of(
                    () -> categoryService.getCategory(userId, id),
                    () -> categoryService.renameCategory(userId, id, "x", 0L),
                    () -> categoryService.deactivateCategory(userId, id, 0L),
                    () -> categoryService.reactivateCategory(userId, id, 0L)
            )) {
                assertEquals("Category not found",
                        assertThrows(NoSuchElementException.class, operation).getMessage());
            }
        }
        assertTrue(categoryRepository.findById(foreignCategory).orElseThrow().isActive());
    }

    // ==========================================
    // CHANGES
    // ==========================================

    @Test
    void shouldRenameWithExpectedVersion() {

        UUID id = create("Food", EXPENSE);
        create("Travel", EXPENSE);

        // Changing only the case does not conflict with itself.
        Long version = categoryService.renameCategory(userId, id, "FOOD", 0L).getVersion();
        assertEquals("FOOD", get(id).getName());
        assertEquals(version, get(id).getVersion());

        assertThrows(ObjectOptimisticLockingFailureException.class,
                () -> categoryService.renameCategory(userId, id, "Meals", 0L));
        assertThrows(DuplicateCategoryException.class,
                () -> categoryService.renameCategory(userId, id, "travel", version));
        assertThrows(IllegalArgumentException.class,
                () -> categoryService.renameCategory(userId, id, " ", version));
        assertThrows(NullPointerException.class,
                () -> categoryService.renameCategory(userId, id, "Meals", null));
        assertEquals("FOOD", get(id).getName());
    }

    @Test
    void shouldNeverWriteTypeOrOwner() {

        // Bypasses the entity API to prove that the mapping ignores the change.
        readCommitted().executeWithoutResult(status -> {
            Category category = categoryRepository.findById(expenseCategory).orElseThrow();
            ReflectionTestUtils.setField(category, "type", INCOME);
            ReflectionTestUtils.setField(category, "user", userRepository.findById(otherUserId).orElseThrow());
            category.rename("Renamed");
        });

        assertEquals("Renamed", get(expenseCategory).getName());
        assertEquals(EXPENSE, get(expenseCategory).getType());
    }

    @Test
    void shouldDefineRepeatedActivationChanges() {

        UUID id = expenseCategory;
        Long inactive = categoryService.deactivateCategory(userId, id, 0L).getVersion();
        assertEquals(inactive, categoryService.deactivateCategory(userId, id, 0L).getVersion());

        assertThrows(ObjectOptimisticLockingFailureException.class,
                () -> categoryService.reactivateCategory(userId, id, 0L));
        Long active = categoryService.reactivateCategory(userId, id, inactive).getVersion();
        assertEquals(active, categoryService.reactivateCategory(userId, id, inactive).getVersion());

        // A delayed duplicate must not undo the reactivation.
        assertThrows(ObjectOptimisticLockingFailureException.class,
                () -> categoryService.deactivateCategory(userId, id, 0L));
        assertTrue(get(id).isActive());
    }

    @Test
    void shouldPreserveTransactionsOfInactiveCategory() {

        UUID confirmed = spendOn(expenseCategory, CONFIRMED, "key-1");
        UUID pending = spendOn(expenseCategory, PENDING, null);
        categoryService.deactivateCategory(userId, expenseCategory, 0L);

        assertThrows(NoSuchElementException.class, () -> spendOn(expenseCategory, CONFIRMED, null));
        assertEquals(confirmed, spendOn(expenseCategory, CONFIRMED, "key-1"));
        lifecycleService.confirmTransaction(userId, pending);
        lifecycleService.reverseTransaction(userId, confirmed, "Mistake");

        assertEquals(expenseCategory, categoryOf(confirmed));
        assertEquals(expenseCategory, categoryOf(pending));
        assertBalance("990", cash);
    }

    // ==========================================
    // CONCURRENCY
    // ==========================================

    @Test
    void shouldCreateNameOnceConcurrently() throws Exception {
        assertInstanceOf(DuplicateCategoryException.class,
                race(() -> create("Food", EXPENSE), () -> create("food", EXPENSE)));
        assertEquals(3, categoryService.listCategories(userId, null, true).size());
    }

    @Test
    void shouldCreateNameWhenConcurrentCreationRollsBack() throws Exception {
        assertInstanceOf(UUID.class,
                race(() -> create("Food", EXPENSE), false, () -> create("food", EXPENSE)));
    }

    @Test
    void shouldRejectSecondOfTwoSimultaneousRenames() throws Exception {
        assertInstanceOf(ObjectOptimisticLockingFailureException.class, race(
                () -> categoryService.renameCategory(userId, expenseCategory, "First", 0L),
                () -> categoryService.renameCategory(userId, expenseCategory, "Second", 0L)));
        assertEquals("First", get(expenseCategory).getName());
    }

    @Test
    void shouldRejectRenamingTwoCategoriesToTheSameName() throws Exception {
        UUID food = create("Food", EXPENSE);
        assertInstanceOf(DuplicateCategoryException.class, race(
                () -> categoryService.renameCategory(userId, food, "Meals", 0L),
                () -> categoryService.renameCategory(userId, expenseCategory, "meals", 0L)));
    }

    @Test
    void shouldRenameAfterConcurrentExpense() throws Exception {
        assertInstanceOf(Category.class, race(
                () -> spendOn(expenseCategory, CONFIRMED, null),
                () -> categoryService.renameCategory(userId, expenseCategory, "Renamed", 0L)));
    }

    // A rename locks the row against new references, so the expense waits for it.
    @Test
    void shouldRegisterExpenseAfterConcurrentRename() throws Exception {
        assertInstanceOf(UUID.class, race(
                () -> categoryService.renameCategory(userId, expenseCategory, "Renamed", 0L),
                () -> spendOn(expenseCategory, CONFIRMED, null)));
        assertBalance("990", cash);
    }

    // Names belong to a user: another one never waits for them.
    @Test
    void shouldNotWaitForNameOfAnotherUser() {
        assertInstanceOf(UUID.class, whileOpen(
                () -> categoryService.createCategory(otherUserId, "Food", EXPENSE),
                () -> create("Food", EXPENSE)));
    }

    @Test
    void shouldNotBlockDeactivationAndExpenseOnEachOther() {

        // Both orders are equivalent to registering the expense first.
        assertInstanceOf(Category.class, whileOpen(
                () -> spendOn(expenseCategory, CONFIRMED, null),
                () -> categoryService.deactivateCategory(userId, expenseCategory, 0L)));
        assertFalse(get(expenseCategory).isActive());

        Long active = categoryService.reactivateCategory(userId, expenseCategory, 1L).getVersion();
        assertInstanceOf(UUID.class, whileOpen(
                () -> categoryService.deactivateCategory(userId, expenseCategory, active),
                () -> spendOn(expenseCategory, CONFIRMED, null)));

        assertFalse(get(expenseCategory).isActive());
        assertBalance("980", cash);
        assertThrows(NoSuchElementException.class, () -> spendOn(expenseCategory, CONFIRMED, null));
    }
}
