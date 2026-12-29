
package com.flowkoin.service;

import com.flowkoin.TestcontainersConfiguration;

import com.flowkoin.model.account.Account;
import com.flowkoin.model.account.AccountType;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionType;
import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.model.user.User;

import com.flowkoin.repository.AccountRepository;
import com.flowkoin.repository.TransactionRepository;
import com.flowkoin.repository.UserRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TransferConcurrencyTest {

    @Autowired
    private TransactionService transactionService;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final LocalDate TRANSFER_DATE =
            LocalDate.of(2026, 12, 5);

    private UUID userId;
    private UUID otherUserId;

    private UUID firstAccountId;
    private UUID secondAccountId;
    private UUID dollarAccountId;
    private UUID foreignAccountId;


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
    // COMMITTED TEST FIXTURES
    // ==========================================

    @BeforeEach
    void setUp() {

        readCommitted().executeWithoutResult(status -> {

            User user = createUser();
            User otherUser = createUser();

            userId = user.getId();
            otherUserId = otherUser.getId();

            firstAccountId = createAccount(
                    user,
                    "BCP",
                    "PEN"
            ).getId();

            secondAccountId = createAccount(
                    user,
                    "Yape",
                    "PEN"
            ).getId();

            dollarAccountId = createAccount(
                    user,
                    "Dollar Account",
                    "USD"
            ).getId();

            foreignAccountId = createAccount(
                    otherUser,
                    "Foreign Account",
                    "PEN"
            ).getId();
        });
    }

    private User createUser() {

        return userRepository.saveAndFlush(
                new User(
                        "Transfer Test User",
                        UUID.randomUUID() + "@example.com",
                        "test-password-hash",
                        "PEN"
                )
        );
    }

    private Account createAccount(
            User user,
            String name,
            String currency
    ) {

        return accountRepository.saveAndFlush(
                new Account(
                        user,
                        name,
                        AccountType.BANK,
                        null,
                        currency,
                        new BigDecimal("1000")
                )
        );
    }


    // ==========================================
    // CLEANUP
    // ==========================================

    @AfterEach
    void cleanUp() {

        if (userId == null) {
            return;
        }

        readCommitted().executeWithoutResult(status -> {

            jdbcTemplate.update(
                    """
                    DELETE FROM transactions
                    WHERE user_id IN (?, ?)
                    """,
                    userId,
                    otherUserId
            );

            jdbcTemplate.update(
                    """
                    DELETE FROM accounts
                    WHERE user_id IN (?, ?)
                    """,
                    userId,
                    otherUserId
            );

            jdbcTemplate.update(
                    """
                    DELETE FROM users
                    WHERE id IN (?, ?)
                    """,
                    userId,
                    otherUserId
            );
        });
    }


    // ==========================================
    // TEST HELPERS
    // ==========================================

    private UUID transfer(
            UUID origin,
            UUID destination,
            String amount
    ) {

        return transactionService.registerTransfer(
                userId,
                origin,
                destination,
                new BigDecimal(amount),
                TRANSFER_DATE,
                "Test internal transfer"
        ).transaction().getId();
    }

    private BigDecimal balance(UUID accountId) {

        return transactionRepository
                .findConfirmedAccountBalance(
                        userId,
                        accountId,
                        TRANSFER_DATE
                )
                .orElseThrow().getAmount();
    }

    private void assertMoneyEquals(
            String expected,
            BigDecimal actual
    ) {

        assertEquals(
                0,
                new BigDecimal(expected).compareTo(actual)
        );
    }

    private void assertTransferCount(long expected) {

        Long count = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM transactions
                WHERE user_id IN (?, ?)
                """,
                Long.class,
                userId,
                otherUserId
        );

        assertEquals(expected, count.longValue());
    }

    private int backendPid() {

        return jdbcTemplate.queryForObject(
                "SELECT pg_backend_pid()",
                Integer.class
        );
    }

    private void awaitRelease(CountDownLatch latch) {

        try {

            if (!latch.await(25, TimeUnit.SECONDS)) {

                throw new IllegalStateException(
                        "Timed out waiting for lock release"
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
    // SUCCESSFUL TRANSFER
    // ==========================================

    @Test
    void shouldRegisterInternalTransfer() {

        UUID transactionId = transfer(
                firstAccountId,
                secondAccountId,
                "300"
        );

        Transaction transaction = transactionRepository
                .findByIdAndUser_Id(
                        transactionId,
                        userId
                )
                .orElseThrow();

        assertEquals(
                TransactionType.TRANSFER,
                transaction.getType()
        );

        assertEquals(
                TransactionStatus.CONFIRMED,
                transaction.getStatus()
        );

        assertEquals(
                firstAccountId,
                transaction.getAccount().getId()
        );

        assertEquals(
                secondAccountId,
                transaction.getDestinationAccount().getId()
        );

        assertNull(transaction.getCategory());

        assertMoneyEquals(
                "300",
                transaction.getAmount()
        );

        assertMoneyEquals(
                "700",
                balance(firstAccountId)
        );

        assertMoneyEquals(
                "1300",
                balance(secondAccountId)
        );

        assertMoneyEquals(
                "2000",
                balance(firstAccountId)
                        .add(balance(secondAccountId))
        );

        assertTransferCount(1);

        assertTrue(
                transactionRepository
                        .findConfirmedTotalsByType(
                                userId,
                                "PEN",
                                TRANSFER_DATE,
                                TRANSFER_DATE.plusDays(1)
                        )
                        .isEmpty()
        );
    }


    // ==========================================
    // SELF-TRANSFER VALIDATION
    // ==========================================

    @Test
    void shouldRejectSelfTransfer() {

        assertThrows(
                IllegalArgumentException.class,
                () -> transfer(
                        firstAccountId,
                        firstAccountId,
                        "100"
                )
        );

        assertTransferCount(0);
    }


    // ==========================================
    // OWNERSHIP VALIDATION
    // ==========================================

    @Test
    void shouldRejectForeignAccounts() {

        assertThrows(
                NoSuchElementException.class,
                () -> transfer(
                        firstAccountId,
                        foreignAccountId,
                        "100"
                )
        );

        assertThrows(
                NoSuchElementException.class,
                () -> transfer(
                        foreignAccountId,
                        firstAccountId,
                        "100"
                )
        );

        assertTransferCount(0);
    }


    // ==========================================
    // CURRENCY VALIDATION
    // ==========================================

    @Test
    void shouldRejectCrossCurrencyTransfer() {

        assertThrows(
                IllegalArgumentException.class,
                () -> transfer(
                        firstAccountId,
                        dollarAccountId,
                        "100"
                )
        );

        assertMoneyEquals(
                "1000",
                balance(firstAccountId)
        );

        assertTransferCount(0);
    }


    // ==========================================
    // ACCOUNT STATUS VALIDATION
    // ==========================================

    @Test
    void shouldRejectInactiveAccounts() {

        jdbcTemplate.update(
                """
                UPDATE accounts
                SET is_active = FALSE,
                    version = version + 1
                WHERE id = ?
                """,
                secondAccountId
        );

        assertThrows(
                IllegalStateException.class,
                () -> transfer(
                        firstAccountId,
                        secondAccountId,
                        "100"
                )
        );

        assertThrows(
                IllegalStateException.class,
                () -> transfer(
                        secondAccountId,
                        firstAccountId,
                        "100"
                )
        );

        assertTransferCount(0);
    }


    // ==========================================
    // MONETARY VALIDATION
    // ==========================================

    @Test
    void shouldRejectNonPositiveAmounts() {

        assertThrows(
                IllegalArgumentException.class,
                () -> transfer(
                        firstAccountId,
                        secondAccountId,
                        "0"
                )
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> transfer(
                        firstAccountId,
                        secondAccountId,
                        "-100"
                )
        );

        assertTransferCount(0);
    }


    // ==========================================
    // ATOMIC ROLLBACK
    // ==========================================

    @Test
    void shouldRollbackTransferCompletely() {

        readCommitted().executeWithoutResult(status -> {

            transfer(
                    firstAccountId,
                    secondAccountId,
                    "300"
            );

            status.setRollbackOnly();
        });

        assertMoneyEquals(
                "1000",
                balance(firstAccountId)
        );

        assertMoneyEquals(
                "1000",
                balance(secondAccountId)
        );

        assertTransferCount(0);
    }


    // ==========================================
    // ISOLATION COMPATIBILITY
    // ==========================================

    @Test
    void shouldRejectIncompatibleIsolation() {

        TransactionTemplate template =
                new TransactionTemplate(transactionManager);

        template.setIsolationLevel(
                TransactionDefinition.ISOLATION_REPEATABLE_READ
        );

        assertThrows(
                IllegalStateException.class,
                () -> template.executeWithoutResult(status -> {

                    transfer(
                            firstAccountId,
                            secondAccountId,
                            "300"
                    );
                })
        );

        assertTransferCount(0);
    }


    // ==========================================
    // ORDERED CONCURRENT TRANSFERS
    // ==========================================

    @Test
    void shouldCompleteOppositeDirectionTransfers()
            throws Exception {

        boolean firstIsLower =
                firstAccountId.compareTo(
                        secondAccountId
                ) < 0;

        UUID lowerAccountId = firstIsLower
                ? firstAccountId
                : secondAccountId;

        UUID higherAccountId = firstIsLower
                ? secondAccountId
                : firstAccountId;

        CountDownLatch continueFirst =
                new CountDownLatch(1);

        CompletableFuture<Integer> firstPid =
                new CompletableFuture<>();

        CompletableFuture<Integer> secondPid =
                new CompletableFuture<>();

        try (ExecutorService executor =
                     Executors.newFixedThreadPool(2)) {

            Future<UUID> first = executor.submit(() ->

                    readCommitted().execute(status -> {

                        int pid = backendPid();

                        // Acquire only the lower account lock.

                        accountRepository.findByIdForUpdate(
                                lowerAccountId,
                                userId
                        ).orElseThrow();

                        firstPid.complete(pid);

                        // Wait for the competing transfer.

                        awaitRelease(continueFirst);

                        // Complete the first transfer.

                        return transfer(
                                lowerAccountId,
                                higherAccountId,
                                "300"
                        );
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
                                    backendPid()
                            );

                            // Opposite financial direction.

                            return transfer(
                                    higherAccountId,
                                    lowerAccountId,
                                    "100"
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

                awaitDatabaseBlocking(
                        blockerPid,
                        blockedPid
                );

                assertFalse(second.isDone());

            } finally {

                continueFirst.countDown();
            }

            UUID firstTransferId = first.get(
                    15,
                    TimeUnit.SECONDS
            );

            UUID secondTransferId = second.get(
                    15,
                    TimeUnit.SECONDS
            );

            assertNotNull(firstTransferId);
            assertNotNull(secondTransferId);

            assertNotEquals(
                    firstTransferId,
                    secondTransferId
            );
        }

        assertMoneyEquals(
                "800",
                balance(lowerAccountId)
        );

        assertMoneyEquals(
                "1200",
                balance(higherAccountId)
        );

        assertMoneyEquals(
                "2000",
                balance(lowerAccountId)
                        .add(balance(higherAccountId))
        );

        assertTransferCount(2);
    }
}
