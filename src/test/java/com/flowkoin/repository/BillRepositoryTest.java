
package com.flowkoin.repository;

import com.flowkoin.TestcontainersConfiguration;

import com.flowkoin.model.account.Account;
import com.flowkoin.model.account.AccountType;
import com.flowkoin.model.billing.Bill;
import com.flowkoin.model.billing.BillPayment;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionSource;
import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.model.transaction.TransactionType;
import com.flowkoin.model.user.User;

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
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class BillRepositoryTest {

    @Autowired
    private BillRepository billRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AccountRepository accountRepository;

    @Autowired
    private TransactionRepository transactionRepository;

    @Autowired
    private EntityManager entityManager;

    private static final LocalDate AS_OF_DATE =
            LocalDate.of(2026, 12, 10);

    private User userA;
    private User userB;

    private Account accountA;

    private Bill partiallyPaidBill;
    private Bill fullyPaidBill;
    private Bill unpaidBill;
    private Bill dueTodayBill;
    private Bill futureBill;
    private Bill undatedBill;
    private Bill foreignBill;


    // ==========================================
    // TEST SETUP
    // ==========================================

    @BeforeEach
    void setUp() {

        userA = createUser("usera@example.com");
        userB = createUser("userb@example.com");

        accountA = accountRepository.saveAndFlush(
                new Account(
                        userA,
                        "BCP",
                        AccountType.BANK,
                        "BCP",
                        "PEN",
                        new BigDecimal("5000")
                )
        );

        partiallyPaidBill = createBill(
                userA,
                "University",
                "1000",
                AS_OF_DATE.minusDays(2)
        );

        fullyPaidBill = createBill(
                userA,
                "Electricity",
                "150",
                AS_OF_DATE.minusDays(4)
        );

        unpaidBill = createBill(
                userA,
                "Internet",
                "100",
                AS_OF_DATE.minusDays(5)
        );

        dueTodayBill = createBill(
                userA,
                "Water",
                "80",
                AS_OF_DATE
        );

        futureBill = createBill(
                userA,
                "Rent",
                "800",
                AS_OF_DATE.plusDays(10)
        );

        undatedBill = createBill(
                userA,
                "Personal debt",
                "300",
                null
        );

        foreignBill = createBill(
                userB,
                "Foreign bill",
                "900",
                AS_OF_DATE.minusDays(10)
        );

        // Confirmed partial payments.

        createPayment(
                partiallyPaidBill,
                accountA,
                "300",
                AS_OF_DATE.minusDays(3)
        );

        createPayment(
                partiallyPaidBill,
                accountA,
                "200",
                AS_OF_DATE
        );

        // Reversed payment.

        Transaction reversedPayment = createPayment(
                partiallyPaidBill,
                accountA,
                "100",
                AS_OF_DATE.minusDays(1)
        );

        reverse(reversedPayment);

        // Simulate an associated transaction whose
        // status has subsequently become pending.

        Transaction pendingPayment = createPayment(
                partiallyPaidBill,
                accountA,
                "50",
                AS_OF_DATE.minusDays(1)
        );

        makePending(pendingPayment);

        // Future-dated confirmed payment.

        createPayment(
                partiallyPaidBill,
                accountA,
                "50",
                AS_OF_DATE.plusDays(1)
        );

        // Fully paid obligation.

        createPayment(
                fullyPaidBill,
                accountA,
                "150",
                AS_OF_DATE.minusDays(3)
        );

        entityManager.flush();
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

    private Bill createBill(
            User user,
            String name,
            String amount,
            LocalDate dueDate
    ) {

        return billRepository.saveAndFlush(
                new Bill(
                        user,
                        name,
                        null,
                        new BigDecimal(amount),
                        "PEN",
                        dueDate,
                        Instant.now()
                )
        );
    }

    private Transaction createPayment(
            Bill bill,
            Account account,
            String amount,
            LocalDate paymentDate
    ) {

        Transaction transaction = Transaction.movement(
                account,
                null,
                TransactionType.EXPENSE,
                new BigDecimal(amount),
                paymentDate,
                null,
                "Bill payment",
                TransactionSource.MANUAL,
                TransactionStatus.CONFIRMED
        );

        transaction = transactionRepository
                .saveAndFlush(transaction);

        BillPayment payment = new BillPayment(
                bill,
                transaction
        );

        entityManager.persist(payment);
        entityManager.flush();

        return transaction;
    }

    private void reverse(Transaction transaction) {

        transaction.reverse(Instant.now(), "Registered by mistake");
        entityManager.flush();
    }

    // Not a real transition: only builds a pending payment.
    private void makePending(Transaction transaction) {

        entityManager.createQuery("""
                        UPDATE Transaction t
                        SET t.status = :status,
                            t.confirmedAt = NULL
                        WHERE t.id = :id
                        """)
                .setParameter("status", TransactionStatus.PENDING)
                .setParameter("id", transaction.getId())
                .executeUpdate();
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
    // BILL PERSISTENCE
    // ==========================================

    @Test
    void shouldPersistBill() {

        Bill bill = billRepository
                .findByIdAndUser_Id(
                        partiallyPaidBill.getId(),
                        userA.getId()
                )
                .orElseThrow();

        assertNotNull(bill.getId());

        assertEquals("University", bill.getName());

        assertEquals(
                userA.getId(),
                bill.getUser().getId()
        );

        assertMoneyEquals(
                "1000",
                bill.getTotalAmount()
        );

        assertEquals("PEN", bill.getCurrency());

        assertEquals(
                AS_OF_DATE.minusDays(2),
                bill.getDueDate()
        );
    }


    // ==========================================
    // BILL OWNERSHIP
    // ==========================================

    @Test
    void shouldNotFindForeignOrMissingBill() {

        assertTrue(
                billRepository.findByIdAndUser_Id(
                        foreignBill.getId(),
                        userA.getId()
                ).isEmpty()
        );

        assertTrue(
                billRepository.findByIdAndUser_Id(
                        UUID.randomUUID(),
                        userA.getId()
                ).isEmpty()
        );
    }


    // ==========================================
    // BILL PAGINATION
    // ==========================================

    @Test
    void shouldPaginateUserBills() {

        Page<Bill> page = billRepository
                .findAllByUser_IdOrderByCreatedAtDescIdAsc(
                        userA.getId(),
                        PageRequest.of(0, 2)
                );

        assertEquals(6L, page.getTotalElements());
        assertEquals(3, page.getTotalPages());
        assertEquals(2, page.getNumberOfElements());

        assertTrue(page.hasNext());

        assertTrue(
                page.getContent()
                        .stream()
                        .allMatch(bill ->
                                bill.getUser()
                                        .getId()
                                        .equals(userA.getId())
                        )
        );
    }


    // ==========================================
    // OUTSTANDING AMOUNTS
    // ==========================================

    @Test
    void shouldCalculateOutstandingAmount() {

        BigDecimal outstanding = billRepository
                .findOutstandingAmount(
                        userA.getId(),
                        partiallyPaidBill.getId(),
                        AS_OF_DATE
                )
                .orElseThrow();

        assertMoneyEquals("500", outstanding);
    }

    @Test
    void shouldIncludePaymentWhenCutoffDateIsReached() {

        BigDecimal outstanding = billRepository
                .findOutstandingAmount(
                        userA.getId(),
                        partiallyPaidBill.getId(),
                        AS_OF_DATE.plusDays(1)
                )
                .orElseThrow();

        assertMoneyEquals("450", outstanding);
    }

    @Test
    void shouldReturnZeroForFullyPaidBill() {

        BigDecimal outstanding = billRepository
                .findOutstandingAmount(
                        userA.getId(),
                        fullyPaidBill.getId(),
                        AS_OF_DATE
                )
                .orElseThrow();

        assertMoneyEquals("0", outstanding);
    }

    @Test
    void shouldPreserveTotalWhenBillHasNoPayments() {

        BigDecimal outstanding = billRepository
                .findOutstandingAmount(
                        userA.getId(),
                        unpaidBill.getId(),
                        AS_OF_DATE
                )
                .orElseThrow();

        assertMoneyEquals("100", outstanding);
    }

    @Test
    void shouldNotReturnForeignOrMissingBillAmount() {

        assertTrue(
                billRepository.findOutstandingAmount(
                        userA.getId(),
                        foreignBill.getId(),
                        AS_OF_DATE
                ).isEmpty()
        );

        assertTrue(
                billRepository.findOutstandingAmount(
                        userA.getId(),
                        UUID.randomUUID(),
                        AS_OF_DATE
                ).isEmpty()
        );
    }


    // ==========================================
    // OVERDUE BILLS
    // ==========================================

    @Test
    void shouldFindOnlyOverdueBills() {

        Page<Bill> firstPage = billRepository
                .findOverdueBills(
                        userA.getId(),
                        AS_OF_DATE,
                        PageRequest.of(0, 1)
                );

        assertEquals(2L, firstPage.getTotalElements());
        assertEquals(2, firstPage.getTotalPages());

        assertEquals(
                unpaidBill.getId(),
                firstPage.getContent().getFirst().getId()
        );

        Page<Bill> secondPage = billRepository
                .findOverdueBills(
                        userA.getId(),
                        AS_OF_DATE,
                        PageRequest.of(1, 1)
                );

        assertEquals(
                partiallyPaidBill.getId(),
                secondPage.getContent().getFirst().getId()
        );

        assertFalse(secondPage.hasNext());
    }


    // ==========================================
    // OVERPAYMENT DETECTION
    // ==========================================

    @Test
    void shouldExposeNegativeOutstandingForOverpayment() {

        Bill bill = entityManager.find(
                Bill.class,
                partiallyPaidBill.getId()
        );

        Account account = entityManager.find(
                Account.class,
                accountA.getId()
        );

        createPayment(
                bill,
                account,
                "600",
                AS_OF_DATE
        );

        entityManager.clear();

        BigDecimal outstanding = billRepository
                .findOutstandingAmount(
                        userA.getId(),
                        bill.getId(),
                        AS_OF_DATE
                )
                .orElseThrow();

        assertMoneyEquals("-100", outstanding);
    }
}
