package com.flowkoin.service;

import com.flowkoin.exception.PendingTransactionsException;
import com.flowkoin.model.account.Account;
import com.flowkoin.model.account.AccountType;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AccountServiceTest extends FinancialIntegrationTest {

    // 21:00 on the 10th in Lima, already the 11th in UTC.
    private static final Instant EVENING = Instant.parse("2026-12-11T02:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 10);

    @Autowired
    private FinancialLockManager lockManager;

    @Autowired
    private Clock clock;

    private AccountService at(Instant instant) {
        return new AccountService(accountRepository, transactionRepository, userRepository,
                lockManager, Clock.fixed(instant, ZoneId.of("America/Lima")));
    }

    private Long version(UUID account) {
        return accountRepository.findById(account).orElseThrow().getVersion();
    }

    private UUID create(AccountType type, String currency, String openingBalance) {
        return accountService.createAccount(
                userId, " Savings ", type, "BCP", currency, new BigDecimal(openingBalance)).getId();
    }

    private UUID pendingTransfer(UUID from, UUID to) {
        return readCommitted().execute(status -> transactionRepository.saveAndFlush(Transaction.transfer(
                accountRepository.findById(from).orElseThrow(), accountRepository.findById(to).orElseThrow(),
                BigDecimal.TEN, DATE, null, null, TransactionSource.MANUAL, PENDING)).getId());
    }

    // ==========================================
    // CREATION AND QUERIES
    // ==========================================

    @Test
    void shouldCreateAccount() {

        UUID id = create(AccountType.BANK, "USD", "150.25");

        Account account = accountService.getAccount(userId, id);
        assertEquals("Savings", account.getName());
        assertEquals("USD", account.getCurrency());
        assertTrue(account.isActive());
        assertMoney("150.25", accountService.getCurrentBalance(userId, id).amount());
    }

    @Test
    void shouldValidateCreation() {

        assertThrows(IllegalArgumentException.class, () -> create(AccountType.CASH, "PEN", "-1"));
        assertThrows(IllegalArgumentException.class, () -> create(AccountType.CASH, "XXXX", "1"));
        assertThrows(ArithmeticException.class, () -> create(AccountType.CASH, "PEN", "0.00001"));
        assertThrows(NullPointerException.class, () -> create(null, "PEN", "1"));
        assertThrows(NoSuchElementException.class, () -> accountService.createAccount(
                UUID.randomUUID(), "x", AccountType.CASH, null, "PEN", BigDecimal.ZERO));

        jdbcTemplate.update("UPDATE users SET active = FALSE WHERE id = ?", userId);
        assertThrows(IllegalStateException.class, () -> create(AccountType.CASH, "PEN", "1"));
        assertEquals(3, accountService.listAccounts(userId).size());
    }

    @Test
    void shouldListActiveOrAllOwnAccounts() {

        accountService.deactivateAccount(userId, cash, version(cash));

        assertEquals(List.of(card, bank, cash),
                accountService.listAccounts(userId).stream().map(Account::getId).toList());
        assertEquals(List.of(card, bank),
                accountService.listActiveAccounts(userId).stream().map(Account::getId).toList());
    }

    @Test
    void shouldNotRevealForeignAccounts() {

        LocalDate end = DATE.plusDays(1);
        UUID missing = UUID.randomUUID();

        for (UUID id : List.of(foreignAccount, missing)) {
            for (var operation : List.<Executable>of(
                    () -> accountService.getAccount(userId, id),
                    () -> accountService.renameAccount(userId, id, "x", 0L),
                    () -> accountService.updateDetails(userId, id, "x", null, 0L),
                    () -> accountService.deactivateAccount(userId, id, 0L),
                    () -> accountService.reactivateAccount(userId, id, 0L),
                    () -> accountService.getCurrentBalance(userId, id).amount(),
                    () -> accountService.getBalanceAt(userId, id, DATE).amount(),
                    () -> accountService.getTransactionHistory(userId, id, DATE, end, 0, 10)
            )) {
                assertEquals("Account not found",
                        assertThrows(NoSuchElementException.class, operation).getMessage());
            }
        }

        assertTrue(accountRepository.findById(foreignAccount).orElseThrow().isActive());
    }

    // ==========================================
    // METADATA
    // ==========================================

    @Test
    void shouldUpdateDetailsWithExpectedVersion() {

        Long initial = version(cash);
        Long updated = accountService.updateDetails(userId, cash, "Wallet", "Home", initial).getVersion();

        Account account = accountService.getAccount(userId, cash);
        assertEquals("Wallet", account.getName());
        assertEquals("Home", account.getInstitution());
        assertEquals(updated, account.getVersion());

        assertThrows(ObjectOptimisticLockingFailureException.class,
                () -> accountService.updateDetails(userId, cash, "Other", null, initial));
        assertThrows(NullPointerException.class,
                () -> accountService.updateDetails(userId, cash, "Other", null, null));
        assertEquals("Wallet", accountService.getAccount(userId, cash).getName());
    }

    @Test
    void shouldNeverWriteImmutableAttributes() {

        // Bypasses the entity API to prove that the mapping ignores the change.
        readCommitted().executeWithoutResult(status -> {
            Account account = accountRepository.findById(cash).orElseThrow();
            ReflectionTestUtils.setField(account, "type", AccountType.CREDIT_CARD);
            ReflectionTestUtils.setField(account, "currency", "USD");
            ReflectionTestUtils.setField(account, "openingBalance", BigDecimal.ZERO);
            ReflectionTestUtils.setField(account, "user", userRepository.findById(otherUserId).orElseThrow());
            account.rename("Renamed");
        });

        Account account = accountService.getAccount(userId, cash);
        assertEquals("Renamed", account.getName());
        assertEquals(AccountType.CASH, account.getType());
        assertEquals("PEN", account.getCurrency());
        assertMoney("1000", account.getOpeningBalance());
    }

    // ==========================================
    // ACTIVATION STATE
    // ==========================================

    @Test
    void shouldDeactivateAndReactivateWithBalance() {

        Long initial = version(cash);
        Long inactive = accountService.deactivateAccount(userId, cash, initial).getVersion();
        assertFalse(accountService.getAccount(userId, cash).isActive());
        assertThrows(IllegalStateException.class, () -> expense(cash, "1"));
        assertBalance("1000", cash);

        // A retry still holds the old version.
        assertEquals(inactive, accountService.deactivateAccount(userId, cash, initial).getVersion());

        assertThrows(ObjectOptimisticLockingFailureException.class,
                () -> accountService.reactivateAccount(userId, cash, initial));
        Long active = accountService.reactivateAccount(userId, cash, inactive).getVersion();
        assertEquals(active, accountService.reactivateAccount(userId, cash, inactive).getVersion());

        // A delayed duplicate must not undo the reactivation.
        assertThrows(ObjectOptimisticLockingFailureException.class,
                () -> accountService.deactivateAccount(userId, cash, initial));
        assertNotNull(expense(cash, "1"));
    }

    @Test
    void shouldBlockDeactivationWhileSourceOrDestinationIsPending() {

        UUID transfer = pendingTransfer(bank, cash);

        for (UUID account : List.of(bank, cash)) {
            assertThrows(PendingTransactionsException.class,
                    () -> accountService.deactivateAccount(userId, account, version(account)));
        }
        assertNotNull(accountService.deactivateAccount(userId, card, version(card)));

        lifecycleService.cancelTransaction(userId, transfer, "Mistake");
        accountService.deactivateAccount(userId, bank, version(bank));
        accountService.deactivateAccount(userId, cash, version(cash));
    }

    @Test
    void shouldKeepRetriesAndReversalsWorkingAfterDeactivation() {

        UUID expense = expense(cash, "100", DATE, CONFIRMED, "key-1");
        UUID payment = payBill(cash, "200", "key-2");
        accountService.deactivateAccount(userId, cash, version(cash));

        assertEquals(expense, expense(cash, "100", DATE, CONFIRMED, "key-1"));
        assertEquals(payment, payBill(cash, "200", "key-2"));

        lifecycleService.reverseTransaction(userId, expense, "Mistake");
        lifecycleService.reverseTransaction(userId, transactionOf(payment), "Bounced");
        assertMoney("1000", accountService.getCurrentBalance(userId, cash).amount());
        assertFalse(accountService.getAccount(userId, cash).isActive());
    }

    // ==========================================
    // BALANCES
    // ==========================================

    @Test
    void shouldCountOnlyConfirmedMovements() {

        income(cash, "500", DATE, CONFIRMED);
        income(cash, "70", DATE, PENDING);
        lifecycleService.cancelTransaction(userId, income(cash, "80", DATE, PENDING), "x");
        transactionService.registerTransfer(userId, cash, bank, new BigDecimal("300.75"), DATE, null);

        assertMoney("1199.25", accountService.getBalanceAt(userId, cash, DATE).amount());
        assertMoney("1300.75", accountService.getBalanceAt(userId, bank, DATE).amount());
    }

    @Test
    void shouldApplyReversalToPastBalances() {

        UUID id = expense(cash, "400");
        LocalDate later = DATE.plusDays(1);
        assertMoney("600", accountService.getBalanceAt(userId, cash, later).amount());

        lifecycleService.reverseTransaction(userId, id, "Mistake");
        assertMoney("1000", accountService.getBalanceAt(userId, cash, later).amount());
    }

    @Test
    void shouldCalculateBalancePerDay() {

        expense(cash, "100", LocalDate.of(2020, 1, 10), CONFIRMED, null);

        // Both dates precede the creation of the account.
        assertMoney("1000", accountService.getBalanceAt(userId, cash, LocalDate.of(2020, 1, 9)).amount());
        assertMoney("900", accountService.getBalanceAt(userId, cash, LocalDate.of(2020, 1, 10)).amount());
    }

    @Test
    void shouldUseLocalDayAndExcludeFutureMovements() {

        income(cash, "10", TODAY, CONFIRMED);
        income(cash, "500", TODAY.plusDays(1), CONFIRMED);

        AccountService evening = at(EVENING);
        assertMoney("1010", evening.getCurrentBalance(userId, cash).amount());
        assertThrows(IllegalArgumentException.class,
                () -> evening.getBalanceAt(userId, cash, TODAY.plusDays(1)).amount());

        // Three hours later it is the 11th in Lima.
        assertMoney("1510", at(EVENING.plusSeconds(3 * 3600)).getCurrentBalance(userId, cash).amount());
        assertEquals(ZoneId.of("America/Lima"), clock.getZone());
    }

    // ==========================================
    // HISTORY
    // ==========================================

    @Test
    void shouldPageHistoryInStableOrder() {

        List<UUID> ids = new ArrayList<>();
        for (int day = 0; day < 5; day++) {
            ids.addFirst(expense(cash, "1", DATE.plusDays(day), CONFIRMED, null));
        }
        // Same date and creation time: only the ID breaks the tie.
        jdbcTemplate.update("""
                UPDATE transactions SET transaction_date = ?, created_at = '2026-12-01T00:00:00Z'
                WHERE user_id = ?
                """, DATE, userId);
        ids.sort(Comparator.comparing(UUID::toString));

        List<UUID> paged = new ArrayList<>();
        for (int page = 0; page < 3; page++) {
            Page<Transaction> result = accountService.getTransactionHistory(
                    userId, cash, DATE, DATE.plusDays(1), page, 2);
            assertEquals(5, result.getTotalElements());
            result.forEach(transaction -> paged.add(transaction.getId()));
        }

        assertEquals(ids, paged);
        assertEquals(5, new HashSet<>(paged).size());
    }

    @Test
    void shouldIncludeBothSidesOfTransferAndBoundDates() {

        UUID transfer = transactionService.registerTransfer(userId, bank, cash, BigDecimal.TEN, DATE, null).transaction().getId();
        expense(cash, "1", DATE.minusDays(1), CONFIRMED, null);
        expense(cash, "1", DATE.plusDays(1), CONFIRMED, null);

        for (UUID account : List.of(bank, cash)) {
            assertEquals(List.of(transfer), accountService
                    .getTransactionHistory(userId, account, DATE, DATE.plusDays(1), 0, 100)
                    .map(Transaction::getId).getContent());
        }
    }

    @Test
    void shouldValidateHistoryRequest() {

        LocalDate end = DATE.plusDays(1);

        for (int size : new int[]{0, -1, 101}) {
            assertThrows(IllegalArgumentException.class,
                    () -> accountService.getTransactionHistory(userId, cash, DATE, end, 0, size));
        }
        assertThrows(IllegalArgumentException.class,
                () -> accountService.getTransactionHistory(userId, cash, DATE, end, -1, 10));
        assertThrows(IllegalArgumentException.class,
                () -> accountService.getTransactionHistory(userId, cash, DATE, DATE, 0, 10));
    }
}
