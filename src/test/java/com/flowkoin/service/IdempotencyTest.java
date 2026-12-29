package com.flowkoin.service;

import com.flowkoin.exception.IdempotencyConflictException;
import com.flowkoin.exception.InsufficientFundsException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class IdempotencyTest extends FinancialIntegrationTest {

    private UUID keyed(UUID account, String amount) {
        return expense(account, amount, DATE, CONFIRMED, "key-1");
    }

    private UUID transfer(String amount, String key) {
        return transactionService.registerTransfer(userId, bank, cash, new BigDecimal(amount), DATE, null, key).transaction().getId();
    }

    // ==========================================
    // REPLAY AND CONFLICT
    // ==========================================

    // The canonical text is written out here on purpose, apart from the service.
    @Test
    void shouldKeepFingerprintsOfStoredRequests() throws Exception {

        expense(cash, "100", DATE, CONFIRMED, "expense-key");
        transfer("50", "transfer-key");
        payBill(cash, "70", "payment-key");

        assertFingerprint("expense-key", "v1|7:EXPENSE|36:" + cash + "|-|8:100.0000|10:" + DATE
                + "|7:Expense|9:CONFIRMED");
        assertFingerprint("transfer-key", "v1|8:TRANSFER|36:" + bank + "|36:" + cash
                + "|7:50.0000|10:" + DATE + "|-");
        assertFingerprint("payment-key", "v1|12:BILL_PAYMENT|36:" + bill + "|36:" + cash
                + "|7:70.0000|10:" + DATE);
    }

    private void assertFingerprint(String key, String canonical) throws Exception {
        assertEquals(
                HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                        .digest(canonical.getBytes(StandardCharsets.UTF_8))),
                jdbcTemplate.queryForObject(
                        "SELECT request_fingerprint FROM transactions WHERE idempotency_key = ?",
                        String.class, key));
    }

    @Test
    void shouldTellReplayFromRegistration() {
        for (boolean replayed : new boolean[]{false, true}) {
            RegisteredTransaction result = transactionService.registerTransfer(
                    userId, bank, cash, BigDecimal.TEN, DATE, null, "key-1");
            assertEquals(replayed, result.replayed());
            assertMoney("10", result.transaction().getAmount());
        }
    }

    @Test
    void shouldRejectKeyOfAnotherOperation() {
        payBill(bank, "70", "key-1");
        assertThrows(IdempotencyConflictException.class, () -> keyed(bank, "70"));
        assertThrows(IdempotencyConflictException.class, () -> transfer("70", "key-1"));
        assertTransactionCount(1);
    }

    @Test
    void shouldReturnOriginalForSameRequest() {
        assertEquals(keyed(cash, "100"), keyed(cash, "100.00"));
        assertEquals(transfer("50", "key-2"), transfer("50", "key-2"));
        assertEquals(payBill(bank, "70", "key-3"), payBill(bank, "70", "key-3"));
        assertTransactionCount(3);
        assertOutstanding("430");
    }

    @Test
    void shouldRejectSameKeyForDifferentRequest() {

        keyed(cash, "100");

        assertThrows(IdempotencyConflictException.class, () -> keyed(cash, "101"));
        assertThrows(IdempotencyConflictException.class, () -> keyed(bank, "100"));
        assertThrows(IdempotencyConflictException.class,
                () -> expense(cash, "100", DATE.plusDays(1), CONFIRMED, "key-1"));
        assertThrows(IdempotencyConflictException.class,
                () -> expense(cash, "100", DATE, PENDING, "key-1"));
        assertThrows(IdempotencyConflictException.class, () -> transfer("100", "key-1"));
        assertThrows(IdempotencyConflictException.class, () -> payBill(cash, "100", "key-1"));
        assertTransactionCount(1);
    }

    @Test
    void shouldScopeKeysByUser() {
        keyed(cash, "100");
        assertNotNull(transactionService.registerExpense(
                otherUserId, foreignAccount, null, BigDecimal.ONE, DATE, null, CONFIRMED, "key-1").transaction().getId());
    }

    @Test
    void shouldReplayAfterBalanceBillAndAccountChanged() {

        UUID expense = keyed(cash, "900");
        UUID payment = payBill(bank, "500", "key-2");
        expense(cash, "100");
        expense(bank, "500");
        jdbcTemplate.update("UPDATE accounts SET is_active = FALSE WHERE user_id = ?", userId);

        assertEquals(expense, keyed(cash, "900"));
        assertEquals(payment, payBill(bank, "500", "key-2"));
    }

    @Test
    void shouldReplayReversedTransactionWithoutRegisteringItAgain() {
        UUID id = keyed(cash, "100");
        lifecycleService.reverseTransaction(userId, id, "Mistake");

        assertEquals(id, keyed(cash, "100"));
        assertBalance("1000", cash);
    }

    // ==========================================
    // ATOMICITY
    // ==========================================

    @Test
    void shouldNotConsumeKeyWhenOperationFails() {
        assertThrows(InsufficientFundsException.class, () -> keyed(cash, "1001"));
        assertNotNull(keyed(cash, "1000"));
    }

    @Test
    void shouldRollBackExpenseAndKeyWhenPaymentLinkFails() {

        // Fails after the expense and its key were already inserted.
        jdbcTemplate.execute("""
                CREATE FUNCTION reject_payment() RETURNS trigger LANGUAGE plpgsql
                AS $$ BEGIN RAISE EXCEPTION 'rejected'; END $$
                """);
        jdbcTemplate.execute("""
                CREATE TRIGGER reject_payment BEFORE INSERT ON bill_payments
                FOR EACH ROW EXECUTE FUNCTION reject_payment()
                """);

        try {
            assertThrows(RuntimeException.class, () -> payBill(bank, "100", "key-1"));
        } finally {
            jdbcTemplate.execute("DROP FUNCTION reject_payment() CASCADE");
        }

        assertTransactionCount(0);
        assertBalance("1000", bank);
        assertNotNull(payBill(bank, "100", "key-1"));
    }

    // ==========================================
    // CONCURRENT REQUESTS
    // ==========================================

    @Test
    void shouldRegisterOnceForConcurrentDuplicates() throws Exception {

        UUID[] first = new UUID[1];
        Object second = race(() -> first[0] = keyed(cash, "100"), () -> keyed(cash, "100"));

        assertEquals(first[0], second);
        assertTransactionCount(1);
    }

    @Test
    void shouldSerializeSameKeyAcrossDifferentAccounts() throws Exception {

        Object second = race(() -> keyed(cash, "100"), () -> keyed(bank, "100"));

        assertInstanceOf(IdempotencyConflictException.class, second);
        assertBalance("1000", bank);
        assertTransactionCount(1);
    }

    @Test
    void shouldExecuteWaitingRequestWhenFirstRollsBack() throws Exception {

        Object second = race(() -> keyed(cash, "100"), false, () -> keyed(cash, "100"));

        assertInstanceOf(UUID.class, second);
        assertBalance("900", cash);
        assertTransactionCount(1);
    }

    @Test
    void shouldRecoverFromUniqueViolationInNewTransaction() throws Exception {

        // A writer that skips the advisory lock, so only the constraint protects
        // the key. The competitor uses another account to avoid its row lock.
        Object second = race(
                () -> jdbcTemplate.update("""
                        INSERT INTO transactions (
                            id, user_id, account_id, type, amount, currency, source, status,
                            transaction_date, created_at, confirmed_at, idempotency_key, request_fingerprint
                        )
                        VALUES (?, ?, ?, 'EXPENSE', 1, 'PEN', 'MANUAL', 'CONFIRMED', ?, NOW(), NOW(), 'key-1', ?)
                        """, UUID.randomUUID(), userId, cash, DATE, "a".repeat(64)),
                () -> keyed(bank, "100")
        );

        // Without the retry this would be a DataIntegrityViolationException.
        assertInstanceOf(IdempotencyConflictException.class, second);
        assertTransactionCount(1);
    }
}
