
package com.flowkoin.database;

import com.flowkoin.TestcontainersConfiguration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import org.postgresql.util.PSQLException;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

import javax.sql.DataSource;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Savepoint;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@Import(TestcontainersConfiguration.class)
class DatabaseIntegrityTest {

    @Autowired
    private DataSource dataSource;

    private Connection connection;

    private UUID userA;
    private UUID userB;

    private UUID accountA;
    private UUID accountB;
    private UUID accountUSD;
    private UUID foreignAccount;

    private UUID expenseCategory;
    private UUID incomeCategory;
    private UUID foreignCategory;

    private UUID billA;
    private UUID billB;


    // ==========================================
    // TEST SETUP
    // ==========================================

    @BeforeEach
    void setUp() throws SQLException {

        connection = dataSource.getConnection();
        connection.setAutoCommit(false);

        userA = createUser();
        userB = createUser();

        accountA = createAccount(
                userA, "BCP", "PEN", "1000"
        );

        accountB = createAccount(
                userA, "Interbank", "PEN", "500"
        );

        accountUSD = createAccount(
                userA, "Dollar account", "USD", "200"
        );

        foreignAccount = createAccount(
                userB, "BBVA", "PEN", "300"
        );

        expenseCategory = createCategory(
                userA, "Food", "EXPENSE"
        );

        incomeCategory = createCategory(
                userA, "Salary", "INCOME"
        );

        foreignCategory = createCategory(
                userB, "Transport", "EXPENSE"
        );

        billA = createBill(userA, "PEN", "2000");

        billB = createBill(userB, "PEN", "1000");
    }


    // ==========================================
    // TEST CLEANUP
    // ==========================================

    @AfterEach
    void tearDown() throws SQLException {

        if (connection != null) {
            try {
                connection.rollback();
            } finally {
                connection.close();
            }
        }
    }


    // ==========================================
    // 1. VALID FINANCIAL OPERATIONS
    // ==========================================

    @Test
    void shouldAcceptValidFinancialOperations() {

        assertDoesNotThrow(() -> {

            createAccount(
                    userA, "Credit card balance", "PEN", "-500"
            );

            createTransaction(
                    userA,
                    accountA,
                    null,
                    incomeCategory,
                    "INCOME",
                    "1500",
                    "PEN"
            );

            UUID expense = createTransaction(
                    userA,
                    accountA,
                    null,
                    expenseCategory,
                    "EXPENSE",
                    "100",
                    "PEN"
            );

            createTransaction(
                    userA,
                    accountA,
                    accountB,
                    null,
                    "TRANSFER",
                    "200",
                    "PEN"
            );

            createTransaction(
                    userA,
                    accountA,
                    null,
                    null,
                    "EXPENSE",
                    "50",
                    "PEN"
            );

            createBillPayment(
                    userA, billA, expense, "PEN"
            );
        });
    }


    // ==========================================
    // 2. MONETARY CONSTRAINTS
    // ==========================================

    @Test
    void shouldRejectInvalidMonetaryAmounts()
            throws SQLException {

        for (String amount : new String[]{
                "-100", "0", "NaN"
        }) {

            assertRejected(
                    "23514",
                    "chk_transaction_amount",
                    () -> createTransaction(
                            userA,
                            accountA,
                            null,
                            expenseCategory,
                            "EXPENSE",
                            amount,
                            "PEN"
                    )
            );
        }

        for (String amount : new String[]{
                "-100", "0", "NaN"
        }) {

            assertRejected(
                    "23514",
                    "chk_bill_total_amount",
                    () -> createBill(
                            userA, "PEN", amount
                    )
            );
        }

        assertRejected(
                "23514",
                "chk_account_opening_balance",
                () -> createAccount(
                        userA,
                        "Invalid account",
                        "PEN",
                        "NaN"
                )
        );
    }


    // ==========================================
    // 3. TRANSACTION STRUCTURE
    // ==========================================

    @Test
    void shouldRejectInvalidTransactionStructures()
            throws SQLException {

        // Transfer without destination

        assertRejected(
                "23514",
                "chk_transaction_structure",
                () -> createTransaction(
                        userA, accountA, null,
                        null, "TRANSFER", "100", "PEN"
                )
        );

        // Transfer to the same account

        assertRejected(
                "23514",
                "chk_transaction_structure",
                () -> createTransaction(
                        userA, accountA, accountA,
                        null, "TRANSFER", "100", "PEN"
                )
        );

        // Transfer with a category

        assertRejected(
                "23514",
                "chk_transaction_structure",
                () -> createTransaction(
                        userA, accountA, accountB,
                        expenseCategory,
                        "TRANSFER", "100", "PEN"
                )
        );

        // Expense with a destination account

        assertRejected(
                "23514",
                "chk_transaction_structure",
                () -> createTransaction(
                        userA, accountA, accountB,
                        expenseCategory,
                        "EXPENSE", "100", "PEN"
                )
        );
    }


    // ==========================================
    // 4. ACCOUNT AND CATEGORY OWNERSHIP
    // ==========================================

    @Test
    void shouldRejectInvalidOwnershipAndCurrency()
            throws SQLException {

        // Transaction using another user's account

        assertRejected(
                "23503",
                "fk_transactions_account_owner",
                () -> createTransaction(
                        userA, foreignAccount, null,
                        expenseCategory,
                        "EXPENSE", "100", "PEN"
                )
        );

        // Currency mismatch

        assertRejected(
                "23503",
                "fk_transactions_account_owner",
                () -> createTransaction(
                        userA, accountA, null,
                        expenseCategory,
                        "EXPENSE", "100", "USD"
                )
        );

        // Transfer to another user's account

        assertRejected(
                "23503",
                "fk_transactions_destination_owner",
                () -> createTransaction(
                        userA, accountA, foreignAccount,
                        null, "TRANSFER", "100", "PEN"
                )
        );

        // Cross-currency transfer

        assertRejected(
                "23503",
                "fk_transactions_destination_owner",
                () -> createTransaction(
                        userA, accountA, accountUSD,
                        null, "TRANSFER", "100", "PEN"
                )
        );

        // Category belonging to another user

        assertRejected(
                "23503",
                "fk_transactions_category_owner_type",
                () -> createTransaction(
                        userA, accountA, null,
                        foreignCategory,
                        "EXPENSE", "100", "PEN"
                )
        );

        // Expense using an income category

        assertRejected(
                "23503",
                "fk_transactions_category_owner_type",
                () -> createTransaction(
                        userA, accountA, null,
                        incomeCategory,
                        "EXPENSE", "100", "PEN"
                )
        );
    }


    // ==========================================
    // 5. BILL PAYMENT INTEGRITY
    // ==========================================

    @Test
    void shouldRejectInvalidBillPayments()
            throws SQLException {

        UUID transactionA = createTransaction(
                userA, accountA, null,
                expenseCategory,
                "EXPENSE", "100", "PEN"
        );

        UUID transactionB = createTransaction(
                userB, foreignAccount, null,
                foreignCategory,
                "EXPENSE", "100", "PEN"
        );

        UUID transactionUSD = createTransaction(
                userA, accountUSD, null,
                expenseCategory,
                "EXPENSE", "100", "USD"
        );

        // Bill belonging to another user

        assertRejected(
                "23503",
                "fk_bill_payments_bill_owner",
                () -> createBillPayment(
                        userA, billB, transactionA, "PEN"
                )
        );

        // Transaction belonging to another user

        assertRejected(
                "23503",
                "fk_bill_payments_transaction_owner",
                () -> createBillPayment(
                        userA, billA, transactionB, "PEN"
                )
        );

        // Currency mismatch

        assertRejected(
                "23503",
                "fk_bill_payments_transaction_owner",
                () -> createBillPayment(
                        userA, billA, transactionUSD, "PEN"
                )
        );

        // Valid bill payment

        createBillPayment(
                userA, billA, transactionA, "PEN"
        );

        // Same transaction used twice

        assertRejected(
                "23505",
                "uk_bill_payments_transaction",
                () -> createBillPayment(
                        userA, billA, transactionA, "PEN"
                )
        );
    }


    // ==========================================
    // 6. UNIQUE CONSTRAINTS
    // ==========================================

    @Test
    void shouldRejectDuplicateCategoriesAndEmails()
            throws SQLException {

        assertRejected(
                "23505",
                "uk_category_user_name_type",
                () -> createCategory(
                        userA, "Food", "EXPENSE"
                )
        );

        assertRejected(
                "23505",
                "uk_users_email",
                () -> execute(
                        """
                        INSERT INTO users (
                            id, name, email,
                            password_hash,
                            default_currency,
                            active, created_at
                        )
                        SELECT
                            ?, name, email,
                            password_hash,
                            default_currency,
                            active, NOW()
                        FROM users
                        WHERE id = ?
                        """,
                        UUID.randomUUID(),
                        userA
                )
        );

        // The same category name is valid
        // for a different user.

        assertDoesNotThrow(() ->
                createCategory(
                        userB, "Food", "EXPENSE"
                )
        );
    }


    // ==========================================
    // ASSERTION HELPER
    // ==========================================

    private void assertRejected(
            String expectedSqlState,
            String expectedConstraint,
            Executable operation
    ) throws SQLException {

        Savepoint savepoint = connection.setSavepoint();

        try {

            SQLException exception = assertThrows(
                    SQLException.class,
                    operation
            );

            assertEquals(
                    expectedSqlState,
                    exception.getSQLState()
            );

            PSQLException postgresException =
                    assertInstanceOf(
                            PSQLException.class,
                            exception
                    );

            assertNotNull(
                    postgresException.getServerErrorMessage()
            );

            assertEquals(
                    expectedConstraint,
                    postgresException
                            .getServerErrorMessage()
                            .getConstraint()
            );

        } finally {

            connection.rollback(savepoint);
            connection.releaseSavepoint(savepoint);
        }
    }


    // ==========================================
    // DATABASE FIXTURES
    // ==========================================

    private UUID createUser() throws SQLException {

        UUID id = UUID.randomUUID();

        execute(
                """
                INSERT INTO users (
                    id, name, email,
                    password_hash, default_currency,
                    active, created_at
                )
                VALUES (?, ?, ?, ?, 'PEN', TRUE, NOW())
                """,
                id,
                "Test User",
                id + "@example.com",
                "test-password-hash"
        );

        return id;
    }


    private UUID createAccount(
            UUID userId,
            String name,
            String currency,
            String openingBalance
    ) throws SQLException {

        UUID id = UUID.randomUUID();

        execute(
                """
                INSERT INTO accounts (
                    id, user_id, name, type,
                    currency, opening_balance,
                    is_active, created_at
                )
                VALUES (
                    ?, ?, ?, 'BANK',
                    ?, CAST(? AS NUMERIC),
                    TRUE, NOW()
                )
                """,
                id,
                userId,
                name,
                currency,
                openingBalance
        );

        return id;
    }


    private UUID createCategory(
            UUID userId,
            String name,
            String type
    ) throws SQLException {

        UUID id = UUID.randomUUID();

        execute(
                """
                INSERT INTO categories (
                    id, user_id, name,
                    type, is_active
                )
                VALUES (?, ?, ?, ?, TRUE)
                """,
                id,
                userId,
                name,
                type
        );

        return id;
    }


    private UUID createBill(
            UUID userId,
            String currency,
            String totalAmount
    ) throws SQLException {

        UUID id = UUID.randomUUID();

        execute(
                """
                INSERT INTO bills (
                    id, user_id, name,
                    total_amount, currency,
                    created_at
                )
                VALUES (
                    ?, ?, 'Test Bill',
                    CAST(? AS NUMERIC), ?, NOW()
                )
                """,
                id,
                userId,
                totalAmount,
                currency
        );

        return id;
    }


    private UUID createTransaction(
            UUID userId,
            UUID accountId,
            UUID destinationAccountId,
            UUID categoryId,
            String type,
            String amount,
            String currency
    ) throws SQLException {

        UUID id = UUID.randomUUID();

        execute(
                """
                INSERT INTO transactions (
                    id, user_id, account_id,
                    destination_account_id,
                    category_id, type,
                    amount, currency,
                    source, status,
                    transaction_date, created_at,
                    confirmed_at
                )
                VALUES (
                    ?, ?, ?, ?, ?, ?,
                    CAST(? AS NUMERIC), ?,
                    'MANUAL', 'CONFIRMED',
                    CURRENT_DATE, NOW(), NOW()
                )
                """,
                id,
                userId,
                accountId,
                destinationAccountId,
                categoryId,
                type,
                amount,
                currency
        );

        return id;
    }


    private UUID createBillPayment(
            UUID userId,
            UUID billId,
            UUID transactionId,
            String currency
    ) throws SQLException {

        UUID id = UUID.randomUUID();

        execute(
                """
                INSERT INTO bill_payments (
                    id, user_id, bill_id,
                    transaction_id, currency
                )
                VALUES (?, ?, ?, ?, ?)
                """,
                id,
                userId,
                billId,
                transactionId,
                currency
        );

        return id;
    }


    // ==========================================
    // JDBC EXECUTION HELPER
    // ==========================================

    private void execute(
            String sql,
            Object... parameters
    ) throws SQLException {

        try (PreparedStatement statement =
                     connection.prepareStatement(sql)) {

            for (int i = 0; i < parameters.length; i++) {

                statement.setObject(
                        i + 1,
                        parameters[i]
                );
            }

            statement.executeUpdate();
        }
    }


    // ==========================================
    // LIFECYCLE AND IDEMPOTENCY CONSTRAINTS
    // ==========================================

    private void updateTransaction(UUID id, String assignments) throws SQLException {
        execute("UPDATE transactions SET " + assignments + " WHERE id = ?", id);
    }

    private UUID createExpense() throws SQLException {
        return createTransaction(
                userA, accountA, null, null, "EXPENSE", "10", "PEN"
        );
    }

    @Test
    void shouldRejectInconsistentLifecycleMetadata() throws SQLException {

        UUID id = createExpense();

        for (String invalid : List.of(
                "confirmed_at = NULL",
                "status = 'PENDING'",
                "status = 'REVERSED'",
                "status = 'REVERSED', reversed_at = NOW()",
                "status = 'REVERSED', reversed_at = NOW(), reversal_reason = ' '",
                "reversed_at = NOW(), reversal_reason = 'x'",
                "status = 'CANCELLED', cancelled_at = NOW(), cancellation_reason = 'x'",
                "status = 'CANCELLED', confirmed_at = NULL, cancelled_at = NOW()"
        )) {
            assertRejected(
                    "23514",
                    "chk_transaction_lifecycle",
                    () -> updateTransaction(id, invalid)
            );
        }

        updateTransaction(id, "status = 'REVERSED', reversed_at = NOW(), reversal_reason = 'x'");
    }

    @Test
    void shouldEnforceIdempotencyKeys() throws SQLException {

        String identified = "idempotency_key = 'key', request_fingerprint = REPEAT('a', 64)";
        UUID first = createExpense();
        UUID second = createExpense();

        for (String invalid : List.of(
                "idempotency_key = 'key'",
                "request_fingerprint = REPEAT('a', 64)",
                "idempotency_key = ' ', request_fingerprint = REPEAT('a', 64)",
                "idempotency_key = 'key', request_fingerprint = 'short'"
        )) {
            assertRejected(
                    "23514",
                    "chk_transaction_idempotency",
                    () -> updateTransaction(first, invalid)
            );
        }

        updateTransaction(first, identified);

        assertRejected(
                "23505",
                "uk_transactions_user_idempotency_key",
                () -> updateTransaction(second, identified)
        );
    }

    @Test
    void shouldRejectInconsistentBillCancellation() throws SQLException {

        for (String invalid : List.of(
                "cancelled_at = NOW()",
                "cancellation_reason = 'x'",
                "cancelled_at = NOW(), cancellation_reason = ' '"
        )) {
            assertRejected(
                    "23514",
                    "chk_bill_cancellation",
                    () -> execute("UPDATE bills SET " + invalid + " WHERE id = ?", billA)
            );
        }

        execute("""
                UPDATE bills
                SET cancelled_at = NOW(), cancellation_reason = 'x'
                WHERE id = ?
                """, billA);
    }
}
