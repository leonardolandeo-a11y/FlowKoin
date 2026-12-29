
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
@Transactional
class BillPaymentRepositoryTest {

    @Autowired
    private BillPaymentRepository billPaymentRepository;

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
    private Account accountB;

    private Bill mainBill;
    private Bill otherBill;
    private Bill unpaidBill;
    private Bill foreignBill;

    private BillPayment firstPayment;
    private BillPayment secondPayment;
    private BillPayment reversedPayment;
    private BillPayment pendingPayment;
    private BillPayment futurePayment;
    private BillPayment foreignPayment;


    // ==========================================
    // TEST SETUP
    // ==========================================

    @BeforeEach
    void setUp() {

        userA = createUser("usera@example.com");
        userB = createUser("userb@example.com");

        accountA = createAccount(userA, "BCP");
        accountB = createAccount(userB, "BBVA");

        mainBill = createBill(
                userA,
                "University",
                "1000"
        );

        otherBill = createBill(
                userA,
                "Rent",
                "1000"
        );

        unpaidBill = createBill(
                userA,
                "Internet",
                "100"
        );

        foreignBill = createBill(
                userB,
                "Foreign obligation",
                "1000"
        );

        // Two different payments with equal amounts.

        firstPayment = createPayment(
                mainBill,
                accountA,
                "300",
                AS_OF_DATE.minusDays(4)
        );

        secondPayment = createPayment(
                mainBill,
                accountA,
                "300",
                AS_OF_DATE.minusDays(3)
        );

        // Reversed payment.

        reversedPayment = createPayment(
                mainBill,
                accountA,
                "100",
                AS_OF_DATE.minusDays(2)
        );

        reverse(reversedPayment.getTransaction());

        // Simulate pending payment data.

        pendingPayment = createPayment(
                mainBill,
                accountA,
                "75",
                AS_OF_DATE.minusDays(1)
        );

        makePending(pendingPayment.getTransaction());

        // Future-dated payment.

        futurePayment = createPayment(
                mainBill,
                accountA,
                "50",
                AS_OF_DATE.plusDays(1)
        );

        // Another bill belonging to the same user.

        createPayment(
                otherBill,
                accountA,
                "400",
                AS_OF_DATE
        );

        // Another user's payment.

        foreignPayment = createPayment(
                foreignBill,
                accountB,
                "500",
                AS_OF_DATE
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

    private Account createAccount(
            User user,
            String name
    ) {

        return accountRepository.saveAndFlush(
                new Account(
                        user,
                        name,
                        AccountType.BANK,
                        name,
                        "PEN",
                        new BigDecimal("5000")
                )
        );
    }

    private Bill createBill(
            User user,
            String name,
            String amount
    ) {

        return billRepository.saveAndFlush(
                new Bill(
                        user,
                        name,
                        null,
                        new BigDecimal(amount),
                        "PEN",
                        AS_OF_DATE.plusDays(5),
                        Instant.now()
                )
        );
    }

    private BillPayment createPayment(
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

        return billPaymentRepository
                .saveAndFlush(payment);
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
    // PAYMENT PERSISTENCE
    // ==========================================

    @Test
    void shouldPersistBillPayment() {

        BillPayment payment = billPaymentRepository
                .findByIdAndUser_Id(
                        firstPayment.getId(),
                        userA.getId()
                )
                .orElseThrow();

        assertNotNull(payment.getId());

        assertEquals(
                userA.getId(),
                payment.getUser().getId()
        );

        assertEquals(
                mainBill.getId(),
                payment.getBill().getId()
        );

        assertEquals(
                firstPayment.getTransaction().getId(),
                payment.getTransaction().getId()
        );

        assertEquals("PEN", payment.getCurrency());

        assertMoneyEquals(
                "300",
                payment.getTransaction().getAmount()
        );
    }


    // ==========================================
    // PAYMENT OWNERSHIP
    // ==========================================

    @Test
    void shouldNotFindForeignOrMissingPayment() {

        assertTrue(
                billPaymentRepository.findByIdAndUser_Id(
                        foreignPayment.getId(),
                        userA.getId()
                ).isEmpty()
        );

        assertTrue(
                billPaymentRepository.findByIdAndUser_Id(
                        UUID.randomUUID(),
                        userA.getId()
                ).isEmpty()
        );
    }


    // ==========================================
    // TRANSACTION ASSOCIATION
    // ==========================================

    @Test
    void shouldFindPaymentByTransaction() {

        UUID transactionId =
                firstPayment.getTransaction().getId();

        BillPayment payment = billPaymentRepository
                .findByTransaction_IdAndUser_Id(
                        transactionId,
                        userA.getId()
                )
                .orElseThrow();

        assertEquals(
                firstPayment.getId(),
                payment.getId()
        );

        assertTrue(
                billPaymentRepository
                        .findByTransaction_IdAndUser_Id(
                                transactionId,
                                userB.getId()
                        ).isEmpty()
        );

        assertTrue(
                billPaymentRepository
                        .findByTransaction_IdAndUser_Id(
                                UUID.randomUUID(),
                                userA.getId()
                        ).isEmpty()
        );
    }

    @Test
    void shouldDetectExistingTransactionAssociations() {

        assertTrue(
                billPaymentRepository
                        .existsByTransaction_IdAndUser_Id(
                                firstPayment
                                        .getTransaction()
                                        .getId(),
                                userA.getId()
                        )
        );

        // A reversed payment still has an association.

        assertTrue(
                billPaymentRepository
                        .existsByTransaction_IdAndUser_Id(
                                reversedPayment
                                        .getTransaction()
                                        .getId(),
                                userA.getId()
                        )
        );

        assertFalse(
                billPaymentRepository
                        .existsByTransaction_IdAndUser_Id(
                                foreignPayment
                                        .getTransaction()
                                        .getId(),
                                userA.getId()
                        )
        );

        assertFalse(
                billPaymentRepository
                        .existsByTransaction_IdAndUser_Id(
                                UUID.randomUUID(),
                                userA.getId()
                        )
        );
    }


    // ==========================================
    // PAYMENT HISTORY
    // ==========================================

    @Test
    void shouldPaginatePaymentHistory() {

        Page<BillPayment> firstPage =
                billPaymentRepository.findPaymentHistory(
                        userA.getId(),
                        mainBill.getId(),
                        PageRequest.of(0, 2)
                );

        assertEquals(5L, firstPage.getTotalElements());
        assertEquals(3, firstPage.getTotalPages());

        assertEquals(
                List.of(
                        futurePayment.getId(),
                        pendingPayment.getId()
                ),
                firstPage.getContent()
                        .stream()
                        .map(BillPayment::getId)
                        .toList()
        );

        Page<BillPayment> secondPage =
                billPaymentRepository.findPaymentHistory(
                        userA.getId(),
                        mainBill.getId(),
                        PageRequest.of(1, 2)
                );

        assertEquals(
                List.of(
                        reversedPayment.getId(),
                        secondPayment.getId()
                ),
                secondPage.getContent()
                        .stream()
                        .map(BillPayment::getId)
                        .toList()
        );

        Page<BillPayment> thirdPage =
                billPaymentRepository.findPaymentHistory(
                        userA.getId(),
                        mainBill.getId(),
                        PageRequest.of(2, 2)
                );

        assertEquals(
                List.of(firstPayment.getId()),
                thirdPage.getContent()
                        .stream()
                        .map(BillPayment::getId)
                        .toList()
        );

        assertFalse(thirdPage.hasNext());
    }

    @Test
    void shouldReturnEmptyHistoryForUnpaidOrForeignBill() {

        assertTrue(
                billPaymentRepository.findPaymentHistory(
                        userA.getId(),
                        unpaidBill.getId(),
                        PageRequest.of(0, 20)
                ).isEmpty()
        );

        assertTrue(
                billPaymentRepository.findPaymentHistory(
                        userA.getId(),
                        foreignBill.getId(),
                        PageRequest.of(0, 20)
                ).isEmpty()
        );
    }


    // ==========================================
    // FINANCIAL AGGREGATIONS
    // ==========================================

    @Test
    void shouldAggregateConfirmedPayments() {

        BigDecimal paidAmount = billPaymentRepository
                .findConfirmedPaidAmount(
                        userA.getId(),
                        mainBill.getId(),
                        AS_OF_DATE
                )
                .orElseThrow();

        assertMoneyEquals("600", paidAmount);

        BigDecimal outstanding = billRepository
                .findOutstandingAmount(
                        userA.getId(),
                        mainBill.getId(),
                        AS_OF_DATE
                )
                .orElseThrow();

        assertMoneyEquals("400", outstanding);

        // Both repositories must agree financially.

        assertMoneyEquals(
                "1000",
                paidAmount.add(outstanding)
        );
    }

    @Test
    void shouldIncludeFuturePaymentWhenDateIsReached() {

        BigDecimal paidAmount = billPaymentRepository
                .findConfirmedPaidAmount(
                        userA.getId(),
                        mainBill.getId(),
                        AS_OF_DATE.plusDays(1)
                )
                .orElseThrow();

        assertMoneyEquals("650", paidAmount);
    }

    @Test
    void shouldReturnZeroForBillWithoutPayments() {

        BigDecimal paidAmount = billPaymentRepository
                .findConfirmedPaidAmount(
                        userA.getId(),
                        unpaidBill.getId(),
                        AS_OF_DATE
                )
                .orElseThrow();

        assertMoneyEquals("0", paidAmount);
    }

    @Test
    void shouldNotReturnAmountForForeignOrMissingBill() {

        assertTrue(
                billPaymentRepository.findConfirmedPaidAmount(
                        userA.getId(),
                        foreignBill.getId(),
                        AS_OF_DATE
                ).isEmpty()
        );

        assertTrue(
                billPaymentRepository.findConfirmedPaidAmount(
                        userA.getId(),
                        UUID.randomUUID(),
                        AS_OF_DATE
                ).isEmpty()
        );
    }


    // ==========================================
    // TRANSACTION UNIQUENESS
    // ==========================================

    @Test
    void shouldRejectDuplicateTransactionAssociation() {

        Bill bill = entityManager.find(
                Bill.class,
                otherBill.getId()
        );

        Transaction transaction = entityManager.find(
                Transaction.class,
                firstPayment.getTransaction().getId()
        );

        BillPayment duplicatePayment = new BillPayment(
                bill,
                transaction
        );

        assertThrows(
                DataIntegrityViolationException.class,
                () -> billPaymentRepository.saveAndFlush(
                        duplicatePayment
                )
        );
    }


    // ==========================================
    // DEFENSIVE FINANCIAL FILTERING
    // ==========================================

    @Test
    void shouldExcludeInvalidNonExpenseAssociation() {

        // Simulate inconsistent data that bypassed
        // the Java domain validation.

        entityManager.createQuery("""
                UPDATE Transaction t
                SET t.type = :type
                WHERE t.id = :id
                """)
                .setParameter(
                        "type",
                        TransactionType.INCOME
                )
                .setParameter(
                        "id",
                        firstPayment
                                .getTransaction()
                                .getId()
                )
                .executeUpdate();

        entityManager.clear();

        BigDecimal paidAmount = billPaymentRepository
                .findConfirmedPaidAmount(
                        userA.getId(),
                        mainBill.getId(),
                        AS_OF_DATE
                )
                .orElseThrow();

        assertMoneyEquals("300", paidAmount);
    }
}
