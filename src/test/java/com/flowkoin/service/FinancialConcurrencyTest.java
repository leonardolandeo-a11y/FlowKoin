package com.flowkoin.service;

import com.flowkoin.exception.BillOverpaymentException;
import com.flowkoin.exception.InsufficientFundsException;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionStatus;
import org.junit.jupiter.api.Test;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class FinancialConcurrencyTest extends FinancialIntegrationTest {

    // ==========================================
    // LIFECYCLE RACES
    // ==========================================

    @Test
    void shouldConfirmOnce() throws Exception {

        UUID id = expense(cash, "600", DATE, PENDING, null);
        Long[] first = new Long[1];

        Object second = race(
                () -> first[0] = lifecycleService.confirmTransaction(userId, id).getVersion(),
                () -> lifecycleService.confirmTransaction(userId, id).getVersion()
        );

        assertEquals(first[0], second);
        assertBalance("400", cash);
    }

    @Test
    void shouldReverseOnce() throws Exception {

        UUID id = expense(cash, "600");
        Long[] first = new Long[1];

        Object second = race(
                () -> first[0] = lifecycleService.reverseTransaction(userId, id, "Mistake").getVersion(),
                () -> lifecycleService.reverseTransaction(userId, id, "Mistake").getVersion()
        );

        assertEquals(first[0], second);
        assertBalance("1000", cash);
    }

    @Test
    void shouldLetOnlyOneOfConfirmAndCancelWin() throws Exception {

        UUID id = expense(cash, "600", DATE, PENDING, null);

        Object second = race(
                () -> lifecycleService.cancelTransaction(userId, id, "Mistake"),
                () -> lifecycleService.confirmTransaction(userId, id)
        );

        assertInstanceOf(IllegalStateException.class, second);
        assertEquals(TransactionStatus.CANCELLED, load(id).getStatus());
        assertBalance("1000", cash);
    }

    @Test
    void shouldSeeConfirmationWhenReversingConcurrently() throws Exception {

        UUID id = expense(cash, "600", DATE, PENDING, null);

        Object second = race(
                () -> lifecycleService.confirmTransaction(userId, id),
                () -> lifecycleService.reverseTransaction(userId, id, "Mistake")
        );

        assertInstanceOf(Transaction.class, second);
        assertEquals(TransactionStatus.REVERSED, load(id).getStatus());
        assertBalance("1000", cash);
    }

    // ==========================================
    // COMPETING FOR FUNDS AND BILLS
    // ==========================================

    @Test
    void shouldNotSpendTheSameFundsTwice() throws Exception {

        Object second = race(
                () -> expense(cash, "600"),
                () -> transactionService.registerTransfer(userId, cash, bank, new BigDecimal("600"), DATE, null).transaction().getId()
        );

        assertInstanceOf(InsufficientFundsException.class, second);
        assertBalance("400", cash);
        assertBalance("1000", bank);
    }

    @Test
    void shouldNotSpendIncomeThatIsBeingReversed() throws Exception {

        UUID salary = income(cash, "500", DATE, CONFIRMED);

        Object second = race(
                () -> lifecycleService.reverseTransaction(userId, salary, "Never received"),
                () -> expense(cash, "1200")
        );

        assertInstanceOf(InsufficientFundsException.class, second);
        assertBalance("1000", cash);
    }

    @Test
    void shouldAcceptPaymentAfterConcurrentReversal() throws Exception {

        UUID paid = transactionOf(payBill(bank, "500", null));

        // Different accounts: only the bill lock serializes them.
        Object second = race(
                () -> lifecycleService.reverseTransaction(userId, paid, "Bounced"),
                () -> payBill(cash, "500", null)
        );

        assertInstanceOf(UUID.class, second);
        assertOutstanding("0");
        assertBalance("1000", bank);
        assertBalance("500", cash);
    }

    @Test
    void shouldRejectPaymentWhenConcurrentReversalRollsBack() throws Exception {

        UUID paid = transactionOf(payBill(bank, "500", null));

        Object second = race(
                () -> lifecycleService.reverseTransaction(userId, paid, "Bounced"),
                false,
                () -> payBill(cash, "500", null)
        );

        assertInstanceOf(BillOverpaymentException.class, second);
        assertOutstanding("0");
    }

    @Test
    void shouldNeverOverdrawUnderLoad() throws Exception {

        int successes = 0;

        try (ExecutorService executor = Executors.newFixedThreadPool(8)) {

            List<Future<Object>> futures = new ArrayList<>();
            for (int i = 0; i < 24; i++) {
                futures.add(executor.submit(() -> outcome(() -> expense(cash, "100"))));
            }

            for (Future<Object> future : futures) {
                Object result = future.get(30, TimeUnit.SECONDS);
                if (result instanceof UUID) {
                    successes++;
                } else {
                    assertInstanceOf(InsufficientFundsException.class, result);
                }
            }
        }

        assertEquals(10, successes);
        assertBalance("0", cash);
    }

    // ==========================================
    // STALE PERSISTENCE CONTEXT
    // ==========================================

    @Test
    void shouldRejectStateThatBecameStaleBeforeTheLock() {

        // Hibernate compares versions when it locks an entity the caller had
        // already loaded, so no decision is ever made on the stale copy.

        UUID id = expense(cash, "100", DATE, PENDING, null);

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            assertThrows(ObjectOptimisticLockingFailureException.class, () -> readCommitted().executeWithoutResult(status -> {
                assertEquals(PENDING, load(id).getStatus());
                await(executor.submit(() -> lifecycleService.cancelTransaction(userId, id, "Mistake")));
                lifecycleService.confirmTransaction(userId, id);
            }));

            assertThrows(ObjectOptimisticLockingFailureException.class, () -> readCommitted().executeWithoutResult(status -> {
                assertTrue(accountRepository.findById(cash).orElseThrow().isActive());
                await(executor.submit(() -> jdbcTemplate.update(
                        "UPDATE accounts SET is_active = FALSE, version = version + 1 WHERE id = ?", cash)));
                expense(cash, "1");
            }));
        }
    }

    private static void await(Future<?> future) {
        try {
            future.get(10, TimeUnit.SECONDS);
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    // ==========================================
    // BOUNDED WAITS AND RETRIES
    // ==========================================

    @Test
    void shouldStopWaitingForLockAfterTimeout() {

        FinancialLockManager impatient = new FinancialLockManager(
                accountRepository, billRepository, transactionRepository, jdbcTemplate, Duration.ofMillis(200));

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            readCommitted().executeWithoutResult(status -> {
                accountRepository.findByIdForUpdate(cash, userId).orElseThrow();
                await(executor.submit(() -> assertThrows(PessimisticLockingFailureException.class,
                        () -> readCommitted().executeWithoutResult(inner -> {
                            impatient.begin();
                            impatient.lockAccounts(userId, List.of(cash));
                        }))));
            });
        }
    }

    @Test
    void shouldRetryAfterDeadlock() throws Exception {

        UUID lower = cash.compareTo(bank) < 0 ? cash : bank;
        UUID higher = lower.equals(cash) ? bank : cash;

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {

            // This transaction breaks the lock order on purpose. Its long
            // deadlock_timeout makes the service the one PostgreSQL aborts.
            Future<Object> transfer = readCommitted().execute(status -> {

                jdbcTemplate.execute("SET LOCAL deadlock_timeout = '30s'");
                accountRepository.findByIdForUpdate(higher, userId).orElseThrow();
                Integer pid = jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Integer.class);

                Future<Object> submitted = executor.submit(() -> outcome(() ->
                        transactionService.registerTransfer(userId, cash, bank, BigDecimal.TEN, DATE, null)));

                awaitBlockedBy(pid);
                accountRepository.findByIdForUpdate(lower, userId).orElseThrow();
                return submitted;
            });

            assertInstanceOf(RegisteredTransaction.class, transfer.get(20, TimeUnit.SECONDS));
        }

        assertTransactionCount(1);
        assertBalance("990", cash);
        assertBalance("1010", bank);
    }
}
