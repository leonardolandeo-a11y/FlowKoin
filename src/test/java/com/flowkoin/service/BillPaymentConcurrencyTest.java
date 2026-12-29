
package com.flowkoin.service;

import com.flowkoin.TestcontainersConfiguration;
import com.flowkoin.exception.BillOverpaymentException;

import com.flowkoin.model.account.Account;
import com.flowkoin.model.account.AccountType;
import com.flowkoin.model.billing.Bill;
import com.flowkoin.model.user.User;

import com.flowkoin.repository.AccountRepository;
import com.flowkoin.repository.BillRepository;
import com.flowkoin.repository.BillPaymentRepository;
import com.flowkoin.repository.UserRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class BillPaymentConcurrencyTest {

    @Autowired
    private BillPaymentService billPaymentService;

    @Autowired
    private BillPaymentRepository billPaymentRepository;

    @Autowired
    private BillRepository billRepository;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final LocalDate PAYMENT_DATE =
            LocalDate.of(2026, 12, 5);

    private Fixture fixture;

    private record Fixture(
            UUID userId,
            UUID firstAccountId,
            UUID secondAccountId,
            UUID billId
    ) {}


    // ==========================================
    // TRANSACTION CONFIGURATION
    // ==========================================

    private TransactionTemplate readCommitted() {

        TransactionTemplate template =
                new TransactionTemplate(transactionManager);

        template.setIsolationLevel(
                TransactionDefinition.ISOLATION_READ_COMMITTED
        );

        template.setTimeout(30);

        return template;
    }


    // ==========================================
    // COMMITTED TEST DATA
    // ==========================================

    @BeforeEach
    void setUp() {

        fixture = readCommitted().execute(status -> {

            User user = userRepository.saveAndFlush(
                    new User(
                            "Concurrency Test User",
                            UUID.randomUUID() + "@example.com",
                            "test-password-hash",
                            "PEN"
                    )
            );

            Account firstAccount =
                    accountRepository.saveAndFlush(
                            new Account(
                                    user,
                                    "BCP",
                                    AccountType.BANK,
                                    "BCP",
                                    "PEN",
                                    new BigDecimal("5000")
                            )
                    );

            Account secondAccount =
                    accountRepository.saveAndFlush(
                            new Account(
                                    user,
                                    "Interbank",
                                    AccountType.BANK,
                                    "Interbank",
                                    "PEN",
                                    new BigDecimal("5000")
                            )
                    );

            Bill bill = billRepository.saveAndFlush(
                    new Bill(
                            user,
                            "University",
                            null,
                            new BigDecimal("1000"),
                            "PEN",
                            PAYMENT_DATE.plusDays(10),
                            Instant.now()
                    )
            );

            return new Fixture(
                    user.getId(),
                    firstAccount.getId(),
                    secondAccount.getId(),
                    bill.getId()
            );
        });

        assertNotNull(fixture);
    }


    // ==========================================
    // CLEAN UP COMMITTED TEST DATA
    // ==========================================

    @AfterEach
    void cleanUp() {

        if (fixture == null) {
            return;
        }

        readCommitted().executeWithoutResult(status -> {

            UUID userId = fixture.userId();

            jdbcTemplate.update(
                    "DELETE FROM bill_payments WHERE user_id = ?",
                    userId
            );

            jdbcTemplate.update(
                    "DELETE FROM transactions WHERE user_id = ?",
                    userId
            );

            jdbcTemplate.update(
                    "DELETE FROM bills WHERE user_id = ?",
                    userId
            );

            jdbcTemplate.update(
                    "DELETE FROM accounts WHERE user_id = ?",
                    userId
            );

            jdbcTemplate.update(
                    "DELETE FROM users WHERE id = ?",
                    userId
            );
        });
    }


    // ==========================================
    // TEST HELPERS
    // ==========================================

    private UUID registerPayment(
            UUID accountId,
            String amount,
            LocalDate date
    ) {

        return billPaymentService.registerPayment(
                fixture.userId(),
                fixture.billId(),
                accountId,
                new BigDecimal(amount),
                date
        ).payment().getId();
    }

    private void assertPaidAmount(String expected) {

        BigDecimal actual = billPaymentRepository
                .findTotalConfirmedPaidAmount(
                        fixture.userId(),
                        fixture.billId()
                )
                .orElseThrow();

        assertEquals(
                0,
                new BigDecimal(expected).compareTo(actual)
        );
    }

    private void assertRecordCounts(long expected) {

        Long transactions = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM transactions
                WHERE user_id = ?
                """,
                Long.class,
                fixture.userId()
        );

        Long payments = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM bill_payments
                WHERE user_id = ?
                """,
                Long.class,
                fixture.userId()
        );

        assertEquals(expected, transactions.longValue());
        assertEquals(expected, payments.longValue());
    }

    private int currentBackendPid() {

        return jdbcTemplate.queryForObject(
                "SELECT pg_backend_pid()",
                Integer.class
        );
    }

    private void awaitRelease(CountDownLatch latch) {

        try {

            if (!latch.await(25, TimeUnit.SECONDS)) {

                throw new IllegalStateException(
                        "Timed out waiting for transaction release"
                );
            }

        } catch (InterruptedException exception) {

            Thread.currentThread().interrupt();

            throw new IllegalStateException(
                    "Transaction interrupted",
                    exception
            );
        }
    }

    private void awaitDatabaseBlocking(
            int blockerPid,
            int blockedPid
    ) throws InterruptedException {

        long deadline = System.nanoTime()
                + TimeUnit.SECONDS.toNanos(10);

        while (System.nanoTime() < deadline) {

            Boolean blocked = jdbcTemplate.queryForObject(
                    """
                    SELECT ? = ANY(pg_blocking_pids(?))
                    """,
                    Boolean.class,
                    blockerPid,
                    blockedPid
            );

            if (Boolean.TRUE.equals(blocked)) {
                return;
            }

            Thread.sleep(25);
        }

        fail("Expected PostgreSQL lock contention");
    }


    // ==========================================
    // SUCCESSFUL PAYMENT
    // ==========================================

    @Test
    void shouldRegisterPaymentAtomically() {

        UUID paymentId = registerPayment(
                fixture.firstAccountId(),
                "300",
                PAYMENT_DATE
        );

        assertNotNull(paymentId);

        assertPaidAmount("300");
        assertRecordCounts(1);
    }


    // ==========================================
    // FUTURE-DATED PAYMENT VALIDATION
    // ==========================================

    @Test
    void shouldConsiderFutureDatedConfirmedPayments() {

        registerPayment(
                fixture.firstAccountId(),
                "700",
                PAYMENT_DATE.plusDays(5)
        );

        assertThrows(
                BillOverpaymentException.class,
                () -> registerPayment(
                        fixture.secondAccountId(),
                        "600",
                        PAYMENT_DATE
                )
        );

        assertPaidAmount("700");
        assertRecordCounts(1);
    }


    // ==========================================
    // TRANSACTION ROLLBACK
    // ==========================================

    @Test
    void shouldRollbackExpenseAndPaymentTogether() {

        readCommitted().executeWithoutResult(status -> {

            registerPayment(
                    fixture.firstAccountId(),
                    "300",
                    PAYMENT_DATE
            );

            status.setRollbackOnly();
        });

        assertPaidAmount("0");
        assertRecordCounts(0);
    }


    // ==========================================
    // MANDATORY PROPAGATION
    // ==========================================

    @Test
    void shouldRequireTransactionForBillLock() {

        assertThrows(
                IllegalTransactionStateException.class,
                () -> billRepository.findByIdForUpdate(
                        fixture.billId(),
                        fixture.userId()
                )
        );
    }


    // ==========================================
    // ISOLATION COMPATIBILITY
    // ==========================================

    @Test
    void shouldRejectIncompatibleTransactionIsolation() {

        TransactionTemplate template =
                new TransactionTemplate(transactionManager);

        template.setIsolationLevel(
                TransactionDefinition.ISOLATION_REPEATABLE_READ
        );

        assertThrows(
                IllegalStateException.class,
                () -> template.executeWithoutResult(status -> {

                    registerPayment(
                            fixture.firstAccountId(),
                            "300",
                            PAYMENT_DATE
                    );
                })
        );

        assertPaidAmount("0");
        assertRecordCounts(0);
    }


    // ==========================================
    // INACTIVE ACCOUNT VALIDATION
    // ==========================================

    @Test
    void shouldRejectPaymentFromInactiveAccount() {

        jdbcTemplate.update(
                """
                UPDATE accounts
                SET is_active = FALSE
                WHERE id = ?
                """,
                fixture.firstAccountId()
        );

        assertThrows(
                IllegalStateException.class,
                () -> registerPayment(
                        fixture.firstAccountId(),
                        "300",
                        PAYMENT_DATE
                )
        );

        assertPaidAmount("0");
        assertRecordCounts(0);
    }


    // ==========================================
    // REAL CONCURRENT OVERPAYMENT
    // ==========================================

    @Test
    void shouldPreventConcurrentBillOverpayment()
            throws Exception {

        CountDownLatch releaseFirst =
                new CountDownLatch(1);

        CompletableFuture<Integer> firstPid =
                new CompletableFuture<>();

        CompletableFuture<Integer> secondPid =
                new CompletableFuture<>();

        try (ExecutorService executor =
                     Executors.newFixedThreadPool(2)) {

            Future<UUID> first = executor.submit(() ->

                    readCommitted().execute(status -> {

                        int pid = currentBackendPid();

                        UUID paymentId = registerPayment(
                                fixture.firstAccountId(),
                                "700",
                                PAYMENT_DATE
                        );

                        // The payment is flushed,
                        // but the transaction has not committed.

                        firstPid.complete(pid);

                        awaitRelease(releaseFirst);

                        return paymentId;
                    })
            );

            Future<UUID> second;

            try {

                int blockerPid = firstPid.get(
                        10,
                        TimeUnit.SECONDS
                );

                second = executor.submit(() ->

                        readCommitted().execute(status -> {

                            secondPid.complete(
                                    currentBackendPid()
                            );

                            return registerPayment(
                                    fixture.secondAccountId(),
                                    "600",
                                    PAYMENT_DATE
                            );
                        })
                );

                int blockedPid = secondPid.get(
                        10,
                        TimeUnit.SECONDS
                );

                assertNotEquals(
                        blockerPid,
                        blockedPid
                );

                // Confirm actual PostgreSQL blocking.

                awaitDatabaseBlocking(
                        blockerPid,
                        blockedPid
                );

                assertFalse(second.isDone());

            } finally {

                // Allow transaction T1 to commit,
                // including when an assertion fails.

                releaseFirst.countDown();
            }

            assertNotNull(
                    first.get(15, TimeUnit.SECONDS)
            );

            ExecutionException exception = assertThrows(
                    ExecutionException.class,
                    () -> second.get(
                            15,
                            TimeUnit.SECONDS
                    )
            );

            assertInstanceOf(
                    BillOverpaymentException.class,
                    exception.getCause()
            );
        }

        // Verify the final committed database state.

        assertPaidAmount("700");
        assertRecordCounts(1);

        BigDecimal outstanding = billRepository
                .findOutstandingAmount(
                        fixture.userId(),
                        fixture.billId(),
                        PAYMENT_DATE
                )
                .orElseThrow();

        assertEquals(
                0,
                new BigDecimal("300")
                        .compareTo(outstanding)
        );
    }
}
