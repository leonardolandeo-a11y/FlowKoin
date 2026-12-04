
package com.flowkoin.repository;

import com.flowkoin.TestcontainersConfiguration;

import com.flowkoin.model.account.Account;
import com.flowkoin.model.account.AccountType;
import com.flowkoin.model.user.User;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionType;
import com.flowkoin.model.transaction.TransactionSource;
import com.flowkoin.model.transaction.TransactionStatus;

import com.flowkoin.repository.projection.TransactionTypeTotal;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class TransactionRepositoryTest {

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private EntityManager entityManager;

    private static final LocalDate START_DATE =
            LocalDate.of(2026, 12, 1);

    private static final LocalDate END_DATE =
            START_DATE.plusMonths(1);

    private static final LocalDate AS_OF_DATE =
            LocalDate.of(2026, 12, 6);

    private User userA;
    private User userB;

    private Account bcp;
    private Account yape;
    private Account dollarAccount;
    private Account emptyAccount;
    private Account foreignAccount;

    private Transaction income;
    private Transaction expense;
    private Transaction outgoingTransfer;
    private Transaction incomingTransfer;
    private Transaction pendingExpense;
    private Transaction reversedIncome;
    private Transaction foreignTransaction;


    // ==========================================
    // TEST SETUP
    // ==========================================

    @BeforeEach
    void setUp() {

        userA = createUser("usera@example.com");
        userB = createUser("userb@example.com");

        bcp = createAccount(
                userA, "BCP", "PEN", "500"
        );

        yape = createAccount(
                userA, "Yape", "PEN", "100"
        );

        dollarAccount = createAccount(
                userA, "USD Account", "USD", "0"
        );

        emptyAccount = createAccount(
                userA, "Empty Account", "PEN", "70"
        );

        foreignAccount = createAccount(
                userB, "BBVA", "PEN", "200"
        );

        // Previous month: included in the balance,
        // but excluded from December reports.

        createMovement(
                bcp,
                TransactionType.INCOME,
                "20",
                START_DATE.minusDays(1),
                TransactionStatus.CONFIRMED
        );

        income = createMovement(
                bcp,
                TransactionType.INCOME,
                "1000",
                START_DATE,
                TransactionStatus.CONFIRMED
        );

        expense = createMovement(
                bcp,
                TransactionType.EXPENSE,
                "200",
                START_DATE.plusDays(1),
                TransactionStatus.CONFIRMED
        );

        outgoingTransfer = createTransfer(
                bcp,
                yape,
                "300",
                START_DATE.plusDays(2)
        );

        incomingTransfer = createTransfer(
                yape,
                bcp,
                "100",
                START_DATE.plusDays(3)
        );

        pendingExpense = createMovement(
                bcp,
                TransactionType.EXPENSE,
                "900",
                START_DATE.plusDays(4),
                TransactionStatus.PENDING
        );

        reversedIncome = createMovement(
                bcp,
                TransactionType.INCOME,
                "700",
                START_DATE.plusDays(5),
                TransactionStatus.CONFIRMED
        );

        // The current entity does not expose
        // a reversal operation yet.

        entityManager.createQuery("""
                UPDATE Transaction t
                SET t.status = :status
                WHERE t.id = :id
                """)
                .setParameter(
                        "status",
                        TransactionStatus.REVERSED
                )
                .setParameter(
                        "id",
                        reversedIncome.getId()
                )
                .executeUpdate();

        // First day of the next month.

        createMovement(
                bcp,
                TransactionType.INCOME,
                "50",
                END_DATE,
                TransactionStatus.CONFIRMED
        );

        // Different currency.

        createMovement(
                dollarAccount,
                TransactionType.INCOME,
                "80",
                START_DATE.plusDays(1),
                TransactionStatus.CONFIRMED
        );

        // Another user's transaction.

        foreignTransaction = createMovement(
                foreignAccount,
                TransactionType.INCOME,
                "999",
                START_DATE.plusDays(1),
                TransactionStatus.CONFIRMED
        );

        entityManager.clear();
    }


    // ==========================================
    // TEST DATA HELPERS
    // ==========================================

    private User createUser(String email) {

        return userRepository.saveAndFlush(
                new User(
                        "Test User",
                        email,
                        "test-password-hash",
                        "PEN"
                )
        );
    }

    private Account createAccount(
            User user,
            String name,
            String currency,
            String openingBalance
    ) {

        return accountRepository.saveAndFlush(
                new Account(
                        user,
                        name,
                        AccountType.BANK,
                        null,
                        currency,
                        new BigDecimal(openingBalance)
                )
        );
    }

    private Transaction createMovement(
            Account account,
            TransactionType type,
            String amount,
            LocalDate date,
            TransactionStatus status
    ) {

        Transaction transaction = Transaction.movement(
                account,
                null,
                type,
                new BigDecimal(amount),
                date,
                null,
                "Test movement",
                TransactionSource.MANUAL,
                status
        );

        return transactionRepository.saveAndFlush(
                transaction
        );
    }

    private Transaction createTransfer(
            Account origin,
            Account destination,
            String amount,
            LocalDate date
    ) {

        Transaction transaction = Transaction.transfer(
                origin,
                destination,
                new BigDecimal(amount),
                date,
                null,
                "Test transfer",
                TransactionSource.MANUAL,
                TransactionStatus.CONFIRMED
        );

        return transactionRepository.saveAndFlush(
                transaction
        );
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


    // ==========================================
    // TRANSACTION PERSISTENCE
    // ==========================================

    @Test
    void shouldPersistTransaction() {

        Transaction transaction = transactionRepository
                .findByIdAndUser_Id(
                        income.getId(),
                        userA.getId()
                )
                .orElseThrow();

        assertNotNull(transaction.getId());

        assertEquals(
                bcp.getId(),
                transaction.getAccount().getId()
        );

        assertEquals(
                TransactionType.INCOME,
                transaction.getType()
        );

        assertEquals(
                TransactionStatus.CONFIRMED,
                transaction.getStatus()
        );

        assertEquals("PEN", transaction.getCurrency());

        assertMoneyEquals(
                "1000",
                transaction.getAmount()
        );
    }


    // ==========================================
    // OWNERSHIP
    // ==========================================

    @Test
    void shouldRejectForeignTransactionLookup() {

        assertTrue(
                transactionRepository.findByIdAndUser_Id(
                        foreignTransaction.getId(),
                        userA.getId()
                ).isEmpty()
        );
    }


    // ==========================================
    // USER HISTORY AND PAGINATION
    // ==========================================

    @Test
    void shouldPaginateUserTransactionHistory() {

        Page<Transaction> page = transactionRepository
                .findAllByUser_IdAndTransactionDateGreaterThanEqualAndTransactionDateLessThanOrderByTransactionDateDescCreatedAtDescIdAsc(
                        userA.getId(),
                        START_DATE,
                        END_DATE,
                        PageRequest.of(0, 3)
                );

        assertEquals(7L, page.getTotalElements());
        assertEquals(3, page.getTotalPages());
        assertEquals(3, page.getNumberOfElements());
        assertTrue(page.hasNext());

        assertEquals(
                List.of(
                        reversedIncome.getId(),
                        pendingExpense.getId(),
                        incomingTransfer.getId()
                ),
                page.getContent()
                        .stream()
                        .map(Transaction::getId)
                        .toList()
        );
    }


    // ==========================================
    // ACCOUNT HISTORY
    // ==========================================

    @Test
    void shouldFindIncomingAndOutgoingTransactions() {

        Page<Transaction> page = transactionRepository
                .findAccountHistory(
                        userA.getId(),
                        bcp.getId(),
                        START_DATE,
                        END_DATE,
                        PageRequest.of(0, 20)
                );

        assertEquals(6L, page.getTotalElements());

        assertEquals(
                List.of(
                        reversedIncome.getId(),
                        pendingExpense.getId(),
                        incomingTransfer.getId(),
                        outgoingTransfer.getId(),
                        expense.getId(),
                        income.getId()
                ),
                page.getContent()
                        .stream()
                        .map(Transaction::getId)
                        .toList()
        );
    }

    @Test
    void shouldCountAccountHistoryAcrossPages() {

        Page<Transaction> page = transactionRepository
                .findAccountHistory(
                        userA.getId(),
                        bcp.getId(),
                        START_DATE,
                        END_DATE,
                        PageRequest.of(0, 2)
                );

        assertEquals(6L, page.getTotalElements());
        assertEquals(3, page.getTotalPages());
        assertEquals(2, page.getNumberOfElements());
    }

    @Test
    void shouldNotReturnForeignAccountHistory() {

        Page<Transaction> page = transactionRepository
                .findAccountHistory(
                        userA.getId(),
                        foreignAccount.getId(),
                        START_DATE,
                        END_DATE,
                        PageRequest.of(0, 20)
                );

        assertTrue(page.isEmpty());
        assertEquals(0L, page.getTotalElements());
    }


    // ==========================================
    // FINANCIAL AGGREGATIONS
    // ==========================================

    @Test
    void shouldCalculateConfirmedIncomeAndExpenses() {

        List<TransactionTypeTotal> totals =
                transactionRepository
                        .findConfirmedTotalsByType(
                                userA.getId(),
                                "PEN",
                                START_DATE,
                                END_DATE
                        );

        Map<TransactionType, BigDecimal> amounts =
                totals.stream()
                        .collect(Collectors.toMap(
                                TransactionTypeTotal::getType,
                                TransactionTypeTotal::getTotal
                        ));

        assertEquals(2, amounts.size());

        assertMoneyEquals(
                "1000",
                amounts.get(TransactionType.INCOME)
        );

        assertMoneyEquals(
                "200",
                amounts.get(TransactionType.EXPENSE)
        );

        assertFalse(
                amounts.containsKey(TransactionType.TRANSFER)
        );
    }

    @Test
    void shouldAggregateCurrenciesSeparately() {

        List<TransactionTypeTotal> totals =
                transactionRepository
                        .findConfirmedTotalsByType(
                                userA.getId(),
                                "USD",
                                START_DATE,
                                END_DATE
                        );

        assertEquals(1, totals.size());

        assertEquals(
                TransactionType.INCOME,
                totals.getFirst().getType()
        );

        assertMoneyEquals(
                "80",
                totals.getFirst().getTotal()
        );
    }

    @Test
    void shouldReturnEmptyTotalsForEmptyPeriod() {

        List<TransactionTypeTotal> totals =
                transactionRepository
                        .findConfirmedTotalsByType(
                                userA.getId(),
                                "PEN",
                                END_DATE.plusMonths(1),
                                END_DATE.plusMonths(2)
                        );

        assertTrue(totals.isEmpty());
    }


    // ==========================================
    // ACCOUNT BALANCE
    // ==========================================

    @Test
    void shouldCalculateConfirmedAccountBalance() {

        BigDecimal balance = transactionRepository
                .findConfirmedAccountBalance(
                        userA.getId(),
                        bcp.getId(),
                        AS_OF_DATE
                )
                .orElseThrow();

        assertMoneyEquals("1120", balance);
    }

    @Test
    void shouldCalculateDestinationAccountBalance() {

        BigDecimal balance = transactionRepository
                .findConfirmedAccountBalance(
                        userA.getId(),
                        yape.getId(),
                        AS_OF_DATE
                )
                .orElseThrow();

        assertMoneyEquals("300", balance);
    }

    @Test
    void shouldPreserveOpeningBalanceWithoutTransactions() {

        BigDecimal balance = transactionRepository
                .findConfirmedAccountBalance(
                        userA.getId(),
                        emptyAccount.getId(),
                        AS_OF_DATE
                )
                .orElseThrow();

        assertMoneyEquals("70", balance);
    }

    @Test
    void shouldCalculateBalanceInAccountCurrency() {

        BigDecimal balance = transactionRepository
                .findConfirmedAccountBalance(
                        userA.getId(),
                        dollarAccount.getId(),
                        AS_OF_DATE
                )
                .orElseThrow();

        assertMoneyEquals("80", balance);
    }

    @Test
    void shouldNotReturnForeignAccountBalance() {

        assertTrue(
                transactionRepository
                        .findConfirmedAccountBalance(
                                userA.getId(),
                                foreignAccount.getId(),
                                AS_OF_DATE
                        ).isEmpty()
        );
    }

    @Test
    void shouldReturnEmptyForMissingAccount() {

        assertTrue(
                transactionRepository
                        .findConfirmedAccountBalance(
                                userA.getId(),
                                UUID.randomUUID(),
                                AS_OF_DATE
                        ).isEmpty()
        );
    }
}
