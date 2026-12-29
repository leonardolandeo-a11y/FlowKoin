package com.flowkoin.service;

import com.flowkoin.TestcontainersConfiguration;
import com.flowkoin.model.account.Account;
import com.flowkoin.model.account.AccountType;
import com.flowkoin.model.billing.Bill;
import com.flowkoin.model.category.Category;
import com.flowkoin.model.category.CategoryType;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.model.user.User;
import com.flowkoin.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Committed fixtures and helpers shared by the financial service tests. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
abstract class FinancialIntegrationTest {

    static final LocalDate DATE = LocalDate.of(2026, 12, 5);
    static final TransactionStatus PENDING = TransactionStatus.PENDING;
    static final TransactionStatus CONFIRMED = TransactionStatus.CONFIRMED;

    @Autowired AccountService accountService;
    @Autowired BillService billService;
    @Autowired CategoryService categoryService;
    @Autowired TransactionService transactionService;
    @Autowired TransactionLifecycleService lifecycleService;
    @Autowired BillPaymentService billPaymentService;
    @Autowired AccountRepository accountRepository;
    @Autowired BillRepository billRepository;
    @Autowired CategoryRepository categoryRepository;
    @Autowired TransactionRepository transactionRepository;
    @Autowired UserRepository userRepository;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired JdbcTemplate jdbcTemplate;

    UUID userId;
    UUID otherUserId;
    UUID cash;
    UUID bank;
    UUID card;
    UUID foreignAccount;
    UUID bill;
    UUID expenseCategory;
    UUID incomeCategory;
    UUID foreignCategory;

    @BeforeEach
    void createFixtures() {

        User user = createUser();
        User otherUser = createUser();
        userId = user.getId();
        otherUserId = otherUser.getId();

        // Opening balance: 1000, except the card.
        cash = createAccount(user, AccountType.CASH, "1000");
        bank = createAccount(user, AccountType.BANK, "1000");
        card = createAccount(user, AccountType.CREDIT_CARD, "0");
        foreignAccount = createAccount(otherUser, AccountType.BANK, "1000");

        bill = billRepository.saveAndFlush(
                new Bill(user, "University", null, new BigDecimal("500"), "PEN", DATE, Instant.now())
        ).getId();

        expenseCategory = createCategory(user, CategoryType.EXPENSE);
        incomeCategory = createCategory(user, CategoryType.INCOME);
        foreignCategory = createCategory(otherUser, CategoryType.EXPENSE);
    }

    @AfterEach
    void deleteFixtures() {
        for (String table : List.of("bill_payments", "transactions", "bills", "categories", "accounts")) {
            jdbcTemplate.update("DELETE FROM " + table + " WHERE user_id IN (?, ?)", userId, otherUserId);
        }
        jdbcTemplate.update("DELETE FROM users WHERE id IN (?, ?)", userId, otherUserId);
    }

    private User createUser() {
        return userRepository.saveAndFlush(
                new User("Test User", UUID.randomUUID() + "@example.com", "test-hash", "PEN")
        );
    }

    private UUID createAccount(User user, AccountType type, String openingBalance) {
        return accountRepository.saveAndFlush(
                new Account(user, type.name(), type, null, "PEN", new BigDecimal(openingBalance))
        ).getId();
    }

    private UUID createCategory(User user, CategoryType type) {
        return categoryRepository.saveAndFlush(new Category(user, type.name(), type)).getId();
    }

    // ==========================================
    // OPERATIONS
    // ==========================================

    UUID expense(UUID account, String amount, LocalDate date, TransactionStatus status, String key) {
        return transactionService.registerExpense(
                userId, account, null, new BigDecimal(amount), date, "Expense", status, key
        ).transaction().getId();
    }

    UUID expense(UUID account, String amount) {
        return expense(account, amount, DATE, CONFIRMED, null);
    }

    UUID income(UUID account, String amount, LocalDate date, TransactionStatus status) {
        return transactionService.registerIncome(
                userId, account, null, new BigDecimal(amount), date, "Income", status, null
        ).transaction().getId();
    }

    UUID payBill(UUID account, String amount, String key) {
        return billPaymentService.registerPayment(userId, bill, account, new BigDecimal(amount), DATE, key).payment().getId();
    }

    UUID transactionOf(UUID paymentId) {
        return jdbcTemplate.queryForObject(
                "SELECT transaction_id FROM bill_payments WHERE id = ?", UUID.class, paymentId
        );
    }

    // ==========================================
    // STATE
    // ==========================================

    Transaction load(UUID transactionId) {
        return transactionRepository.findById(transactionId).orElseThrow();
    }

    void assertBalance(String expected, UUID account) {
        assertMoney(expected, transactionRepository
                .findConfirmedAccountBalance(userId, account, LocalDate.of(2100, 1, 1)).orElseThrow().getAmount());
    }

    void assertOutstanding(String expected) {
        assertMoney(expected, billRepository
                .findOutstandingAmount(userId, bill, LocalDate.of(2100, 1, 1)).orElseThrow());
    }

    void assertMoney(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), () -> "expected " + expected + " but was " + actual);
    }

    void assertTransactionCount(int expected) {
        assertEquals(expected, jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM transactions WHERE user_id = ?", Integer.class, userId));
    }

    // ==========================================
    // CONCURRENCY
    // ==========================================

    TransactionTemplate readCommitted() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        return template;
    }

    /**
     * Runs {@code first} in an open transaction, starts {@code second}, and ends
     * the first transaction only once PostgreSQL reports that it blocks another
     * session. Returns the result of the second operation, or its exception.
     */
    Object race(Runnable first, boolean commitFirst, Callable<?> second) throws Exception {

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {

            Future<Object> competitor = readCommitted().execute(status -> {

                first.run();

                Integer pid = jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);
                Future<Object> submitted = executor.submit(() -> outcome(second));

                awaitBlockedBy(pid);

                if (!commitFirst) {
                    status.setRollbackOnly();
                }

                return submitted;
            });

            return competitor.get(20, TimeUnit.SECONDS);
        }
    }

    Object race(Runnable first, Callable<?> second) throws Exception {
        return race(first, true, second);
    }

    // The second operation must finish while the first is still uncommitted.
    Object whileOpen(Runnable first, Callable<?> second) {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            return readCommitted().execute(status -> {
                first.run();
                try {
                    return executor.submit(() -> outcome(second)).get(4, TimeUnit.SECONDS);
                } catch (Exception exception) {
                    throw new AssertionError(exception);
                }
            });
        }
    }

    static Object outcome(Callable<?> operation) {
        try {
            return operation.call();
        } catch (Exception exception) {
            return exception;
        }
    }

    void awaitBlockedBy(int pid) {

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);

        while (System.nanoTime() < deadline) {

            Boolean blocking = jdbcTemplate.queryForObject(
                    """
                    SELECT EXISTS (
                        SELECT 1 FROM pg_locks
                        WHERE NOT granted AND ? = ANY(pg_blocking_pids(pid))
                    )
                    """, Boolean.class, pid);

            if (Boolean.TRUE.equals(blocking)) {
                return;
            }

            Thread.onSpinWait();
        }

        fail("Expected PostgreSQL lock contention");
    }
}
