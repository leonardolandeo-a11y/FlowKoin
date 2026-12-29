
package com.flowkoin.service;

import com.flowkoin.TestcontainersConfiguration;

import com.flowkoin.model.account.Account;
import com.flowkoin.model.account.AccountType;
import com.flowkoin.model.user.User;

import com.flowkoin.repository.AccountRepository;
import com.flowkoin.repository.UserRepository;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class AccountOptimisticLockingTest {

    @Autowired
    private AccountService accountService;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private UUID userId;
    private UUID otherUserId;
    private UUID accountId;


    // ==========================================
    // TRANSACTION CONFIGURATION
    // ==========================================

    private TransactionTemplate newTransaction() {

        TransactionTemplate template =
                new TransactionTemplate(transactionManager);

        template.setPropagationBehavior(
                TransactionDefinition.PROPAGATION_REQUIRES_NEW
        );

        template.setIsolationLevel(
                TransactionDefinition.ISOLATION_READ_COMMITTED
        );

        template.setTimeout(30);

        return template;
    }


    // ==========================================
    // TEST SETUP
    // ==========================================

    @BeforeEach
    void setUp() {

        newTransaction().executeWithoutResult(status -> {

            User user = createUser();
            User otherUser = createUser();

            Account account = accountRepository.saveAndFlush(
                    new Account(
                            user,
                            "BCP",
                            AccountType.BANK,
                            "BCP",
                            "PEN",
                            new BigDecimal("1000")
                    )
            );

            userId = user.getId();
            otherUserId = otherUser.getId();
            accountId = account.getId();
        });
    }

    private User createUser() {

        return userRepository.saveAndFlush(
                new User(
                        "Optimistic Locking Test",
                        UUID.randomUUID() + "@example.com",
                        "test-password-hash",
                        "PEN"
                )
        );
    }


    // ==========================================
    // CLEANUP
    // ==========================================

    @AfterEach
    void cleanUp() {

        if (accountId == null) {
            return;
        }

        newTransaction().executeWithoutResult(status -> {

            jdbcTemplate.update(
                    "DELETE FROM accounts WHERE id = ?",
                    accountId
            );

            jdbcTemplate.update(
                    "DELETE FROM users WHERE id = ?",
                    userId
            );

            jdbcTemplate.update(
                    "DELETE FROM users WHERE id = ?",
                    otherUserId
            );
        });
    }


    // ==========================================
    // TEST HELPERS
    // ==========================================

    private Account loadAccount() {

        return accountRepository
                .findByIdAndUser_Id(accountId, userId)
                .orElseThrow();
    }


    // ==========================================
    // VERSION INITIALIZATION
    // ==========================================

    @Test
    void shouldInitializeEntityVersion() {

        Account account = loadAccount();

        assertNotNull(account.getVersion());

        assertEquals(
                0L,
                account.getVersion().longValue()
        );
    }


    // ==========================================
    // SUCCESSFUL OPTIMISTIC UPDATE
    // ==========================================

    @Test
    void shouldIncrementVersionAfterModification() {

        Long newVersion = accountService.renameAccount(
                userId,
                accountId,
                "Savings",
                0L
        ).getVersion();

        assertEquals(1L, newVersion.longValue());

        Account account = loadAccount();

        assertEquals("Savings", account.getName());

        assertEquals(
                1L,
                account.getVersion().longValue()
        );
    }


    // ==========================================
    // STALE CLIENT REQUEST
    // ==========================================

    @Test
    void shouldRejectStaleClientVersion() {

        accountService.renameAccount(
                userId,
                accountId,
                "Savings",
                0L
        );

        assertThrows(
                ObjectOptimisticLockingFailureException.class,
                () -> accountService.renameAccount(
                        userId,
                        accountId,
                        "Personal",
                        0L
                )
        );

        Account account = loadAccount();

        assertEquals("Savings", account.getName());

        assertEquals(
                1L,
                account.getVersion().longValue()
        );
    }


    // ==========================================
    // OWNERSHIP VALIDATION
    // ==========================================

    @Test
    void shouldRejectForeignAccountModification() {

        assertThrows(
                NoSuchElementException.class,
                () -> accountService.renameAccount(
                        otherUserId,
                        accountId,
                        "Unauthorized change",
                        0L
                )
        );

        Account account = loadAccount();

        assertEquals("BCP", account.getName());

        assertEquals(
                0L,
                account.getVersion().longValue()
        );
    }


    // ==========================================
    // DOMAIN VALIDATION
    // ==========================================

    @Test
    void shouldRejectInvalidAccountName() {

        assertThrows(
                IllegalArgumentException.class,
                () -> accountService.renameAccount(
                        userId,
                        accountId,
                        "   ",
                        0L
                )
        );

        Account account = loadAccount();

        assertEquals("BCP", account.getName());

        assertEquals(
                0L,
                account.getVersion().longValue()
        );
    }


    // ==========================================
    // REAL OPTIMISTIC LOCKING CONFLICT
    // ==========================================

    @Test
    void shouldPreventLostUpdateBetweenTransactions() {

        assertThrows(
                ObjectOptimisticLockingFailureException.class,
                () -> newTransaction()
                        .executeWithoutResult(firstStatus -> {

                            // T1 reads version 0.

                            Account staleAccount = loadAccount();

                            assertEquals(
                                    0L,
                                    staleAccount.getVersion().longValue()
                            );


                            // Suspend T1.
                            // Start an independent transaction T2.

                            newTransaction().executeWithoutResult(
                                    secondStatus -> {

                                        Account currentAccount = loadAccount();

                                        assertEquals(
                                                0L,
                                                currentAccount.getVersion().longValue()
                                        );

                                        currentAccount.rename("Savings");

                                        accountRepository.flush();

                                        assertEquals(
                                                1L,
                                                currentAccount.getVersion().longValue()
                                        );
                                    });


                            // T2 has committed.
                            // Resume T1, which still holds version 0.

                            staleAccount.rename("Personal");


                            // Hibernate must reject the stale update.

                            accountRepository.flush();
                        }));


        // Verify the final committed database state.

        Account account = loadAccount();

        assertEquals("Savings", account.getName());

        assertEquals(
                1L,
                account.getVersion().longValue()
        );
    }
}
