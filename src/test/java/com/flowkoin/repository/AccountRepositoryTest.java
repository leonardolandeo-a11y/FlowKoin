
package com.flowkoin.repository;

import com.flowkoin.TestcontainersConfiguration;
import com.flowkoin.model.account.Account;
import com.flowkoin.model.account.AccountType;
import com.flowkoin.model.user.User;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class AccountRepositoryTest {

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManager entityManager;

    private User userA;
    private User userB;

    private Account bcpAccount;
    private Account yapeAccount;
    private Account inactiveAccount;
    private Account foreignAccount;


    // ==========================================
    // TEST SETUP
    // ==========================================

    @BeforeEach
    void setUp() {

        userA = userRepository.saveAndFlush(
                new User(
                        "User A",
                        "usera@example.com",
                        "test-password-hash",
                        "PEN"
                )
        );

        userB = userRepository.saveAndFlush(
                new User(
                        "User B",
                        "userb@example.com",
                        "test-password-hash",
                        "PEN"
                )
        );

        bcpAccount = createAccount(
                userA,
                "BCP",
                AccountType.BANK,
                "BCP",
                "PEN",
                "1000.0000"
        );

        yapeAccount = createAccount(
                userA,
                "Yape",
                AccountType.WALLET,
                "Yape",
                "PEN",
                "500.0000"
        );

        inactiveAccount = createAccount(
                userA,
                "Old Account",
                AccountType.BANK,
                "Interbank",
                "PEN",
                "200.0000"
        );

        foreignAccount = createAccount(
                userB,
                "BBVA",
                AccountType.BANK,
                "BBVA",
                "PEN",
                "3000.0000"
        );

        // Use fixed timestamps to test ordering.
        configureAccount(
                bcpAccount.getId(),
                true,
                "2026-12-01T12:00:00Z"
        );

        configureAccount(
                yapeAccount.getId(),
                true,
                "2026-12-02T12:00:00Z"
        );

        configureAccount(
                inactiveAccount.getId(),
                false,
                "2026-11-30T12:00:00Z"
        );

        entityManager.clear();
    }


    // ==========================================
    // TEST DATA HELPERS
    // ==========================================

    private Account createAccount(
            User user,
            String name,
            AccountType type,
            String institution,
            String currency,
            String openingBalance
    ) {

        Account account = new Account(
                user,
                name,
                type,
                institution,
                currency,
                new BigDecimal(openingBalance)
        );

        return accountRepository.saveAndFlush(account);
    }

    private void configureAccount(
            UUID accountId,
            boolean active,
            String createdAt
    ) {

        entityManager.createNativeQuery("""
                UPDATE accounts
                SET is_active = :active,
                    created_at = CAST(:createdAt AS timestamptz)
                WHERE id = :id
                """)
                .setParameter("active", active)
                .setParameter("createdAt", createdAt)
                .setParameter("id", accountId)
                .executeUpdate();
    }


    // ==========================================
    // ACCOUNT PERSISTENCE
    // ==========================================

    @Test
    void shouldSaveAccount() {

        Account account = accountRepository
                .findById(bcpAccount.getId())
                .orElseThrow();

        assertNotNull(account.getId());

        assertEquals(
                userA.getId(),
                account.getUser().getId()
        );

        assertEquals("BCP", account.getName());

        assertEquals(
                AccountType.BANK,
                account.getType()
        );

        assertEquals("BCP", account.getInstitution());
        assertEquals("PEN", account.getCurrency());

        assertEquals(
                new BigDecimal("1000.0000"),
                account.getOpeningBalance()
        );

        assertTrue(account.isActive());
        assertNotNull(account.getCreatedAt());
    }


    // ==========================================
    // ACCOUNT OWNERSHIP
    // ==========================================

    @Test
    void shouldFindAccountBelongingToUser() {

        Account account = accountRepository
                .findByIdAndUser_Id(
                        bcpAccount.getId(),
                        userA.getId()
                )
                .orElseThrow();

        assertEquals(
                bcpAccount.getId(),
                account.getId()
        );
    }

    @Test
    void shouldNotFindAccountBelongingToAnotherUser() {

        assertTrue(
                accountRepository.findByIdAndUser_Id(
                        foreignAccount.getId(),
                        userA.getId()
                ).isEmpty()
        );

        assertTrue(
                accountRepository
                        .findByIdAndUser_IdAndActiveTrue(
                                foreignAccount.getId(),
                                userA.getId()
                        ).isEmpty()
        );
    }

    @Test
    void shouldReturnEmptyWhenAccountDoesNotExist() {

        assertTrue(
                accountRepository.findByIdAndUser_Id(
                        UUID.randomUUID(),
                        userA.getId()
                ).isEmpty()
        );
    }


    // ==========================================
    // ACTIVE ACCOUNT
    // ==========================================

    @Test
    void shouldFindActiveAccount() {

        Account account = accountRepository
                .findByIdAndUser_IdAndActiveTrue(
                        bcpAccount.getId(),
                        userA.getId()
                )
                .orElseThrow();

        assertTrue(account.isActive());
    }

    @Test
    void shouldExcludeInactiveAccountFromActiveLookup() {

        assertTrue(
                accountRepository
                        .findByIdAndUser_IdAndActiveTrue(
                                inactiveAccount.getId(),
                                userA.getId()
                        ).isEmpty()
        );

        Account account = accountRepository
                .findByIdAndUser_Id(
                        inactiveAccount.getId(),
                        userA.getId()
                )
                .orElseThrow();

        assertFalse(account.isActive());
    }


    // ==========================================
    // ACCOUNT LISTING
    // ==========================================

    @Test
    void shouldFindAllAccountsBelongingToUser() {

        List<Account> accounts = accountRepository
                .findAllByUser_IdOrderByCreatedAtDescIdAsc(
                        userA.getId()
                );

        List<UUID> actualIds = accounts.stream()
                .map(Account::getId)
                .toList();

        assertEquals(
                List.of(
                        yapeAccount.getId(),
                        bcpAccount.getId(),
                        inactiveAccount.getId()
                ),
                actualIds
        );
    }

    @Test
    void shouldFindOnlyActiveAccountsBelongingToUser() {

        List<Account> accounts = accountRepository
                .findAllByUser_IdAndActiveTrueOrderByCreatedAtDescIdAsc(
                        userA.getId()
                );

        List<UUID> actualIds = accounts.stream()
                .map(Account::getId)
                .toList();

        assertEquals(
                List.of(
                        yapeAccount.getId(),
                        bcpAccount.getId()
                ),
                actualIds
        );

        assertTrue(
                accounts.stream().allMatch(Account::isActive)
        );
    }

    @Test
    void shouldReturnEmptyListWhenUserHasNoAccounts() {

        User user = userRepository.saveAndFlush(
                new User(
                        "New User",
                        "newuser@example.com",
                        "test-password-hash",
                        "PEN"
                )
        );

        assertTrue(
                accountRepository
                        .findAllByUser_IdOrderByCreatedAtDescIdAsc(
                                user.getId()
                        ).isEmpty()
        );

        assertTrue(
                accountRepository
                        .findAllByUser_IdAndActiveTrueOrderByCreatedAtDescIdAsc(
                                user.getId()
                        ).isEmpty()
        );
    }
}
