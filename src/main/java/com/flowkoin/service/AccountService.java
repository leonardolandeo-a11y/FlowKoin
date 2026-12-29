package com.flowkoin.service;

import com.flowkoin.exception.InvalidRequestException;
import com.flowkoin.exception.PendingTransactionsException;
import com.flowkoin.exception.ResourceNotFoundException;
import com.flowkoin.model.account.Account;
import com.flowkoin.model.account.AccountType;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.user.User;
import com.flowkoin.repository.AccountRepository;
import com.flowkoin.repository.TransactionRepository;
import com.flowkoin.repository.UserRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Changes return the account as the operation left it. Reading it again would
 * answer with whatever another request has done since.
 */
@Service
public class AccountService {

    private final AccountRepository accountRepository;
    private final TransactionRepository transactionRepository;
    private final UserRepository userRepository;
    private final FinancialLockManager lockManager;
    private final Clock clock;

    AccountService(
            AccountRepository accountRepository,
            TransactionRepository transactionRepository,
            UserRepository userRepository,
            FinancialLockManager lockManager,
            Clock clock
    ) {
        this.accountRepository = accountRepository;
        this.transactionRepository = transactionRepository;
        this.userRepository = userRepository;
        this.lockManager = lockManager;
        this.clock = clock;
    }

    // ==========================================
    // ACCOUNT CREATION
    // ==========================================

    // institution is optional.
    @Transactional
    public Account createAccount(
            UUID userId,
            String name,
            AccountType type,
            String institution,
            String currency,
            BigDecimal openingBalance
    ) {

        User user = ServiceRequests.activeUser(userRepository, userId);

        return accountRepository.saveAndFlush(
                new Account(user, name, type, institution, currency, openingBalance)
        );
    }

    // ==========================================
    // ACCOUNT QUERIES
    // ==========================================

    public Account getAccount(UUID userId, UUID accountId) {

        Objects.requireNonNull(userId, "User is required");
        Objects.requireNonNull(accountId, "Account is required");

        return accountRepository.findByIdAndUser_Id(accountId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
    }

    public List<Account> listAccounts(UUID userId) {
        Objects.requireNonNull(userId, "User is required");
        return accountRepository.findAllByUser_IdOrderByCreatedAtDescIdAsc(userId);
    }

    public List<Account> listActiveAccounts(UUID userId) {
        Objects.requireNonNull(userId, "User is required");
        return accountRepository.findAllByUser_IdAndActiveTrueOrderByCreatedAtDescIdAsc(userId);
    }

    // ==========================================
    // OPTIMISTIC ACCOUNT UPDATES
    // ==========================================

    @Transactional
    public Account renameAccount(
            UUID userId,
            UUID accountId,
            String name,
            Long expectedVersion
    ) {

        Objects.requireNonNull(expectedVersion, "Account version is required");
        lockManager.limitLockWait();

        Account account = getAccount(userId, accountId);
        requireVersion(account, expectedVersion);
        account.rename(name);

        // Writes now, so that a concurrent update fails here and the
        // returned account is the stored one.
        accountRepository.flush();

        return account;
    }

    // Replaces name and institution; a null institution clears it.
    @Transactional
    public Account updateDetails(
            UUID userId,
            UUID accountId,
            String name,
            String institution,
            Long expectedVersion
    ) {

        Objects.requireNonNull(expectedVersion, "Account version is required");
        lockManager.limitLockWait();

        Account account = getAccount(userId, accountId);
        requireVersion(account, expectedVersion);
        account.updateDetails(name, institution);
        accountRepository.flush();

        return account;
    }

    private void requireVersion(Account account, Long expectedVersion) {
        if (!Objects.equals(account.getVersion(), expectedVersion)) {
            throw new ObjectOptimisticLockingFailureException(Account.class, account.getId());
        }
    }

    // ==========================================
    // ACTIVATION STATE
    // ==========================================

    // Financial operations do not change the account version, so a version check
    // alone would miss them. Taking their account lock means each one finishes
    // before these checks or starts after the account is already inactive.
    //
    // Requesting the current state is a no-op for any expectedVersion, so a
    // client can retry after losing the response.
    @FinancialOperation
    public Account deactivateAccount(UUID userId, UUID accountId, Long expectedVersion) {

        Account account = lockAccount(userId, accountId, expectedVersion);

        if (!account.isActive()) {
            return account;
        }

        requireVersion(account, expectedVersion);

        if (transactionRepository.existsPendingByAccount(userId, accountId)) {
            throw new PendingTransactionsException();
        }

        account.deactivate();

        return accountRepository.saveAndFlush(account);
    }

    @FinancialOperation
    public Account reactivateAccount(UUID userId, UUID accountId, Long expectedVersion) {

        Account account = lockAccount(userId, accountId, expectedVersion);

        if (account.isActive()) {
            return account;
        }

        requireVersion(account, expectedVersion);
        account.reactivate();

        return accountRepository.saveAndFlush(account);
    }

    private Account lockAccount(UUID userId, UUID accountId, Long expectedVersion) {

        Objects.requireNonNull(userId, "User is required");
        Objects.requireNonNull(accountId, "Account is required");
        Objects.requireNonNull(expectedVersion, "Account version is required");

        lockManager.begin();

        return lockManager.lockAccounts(userId, List.of(accountId)).get(accountId);
    }

    // ==========================================
    // BALANCES
    // ==========================================

    public AccountBalance getCurrentBalance(UUID userId, UUID accountId) {
        return getBalanceAt(userId, accountId, LocalDate.now(clock));
    }

    // End-of-day balance. The opening balance precedes every recorded
    // transaction, so it also applies to dates before the account was created.
    public AccountBalance getBalanceAt(UUID userId, UUID accountId, LocalDate date) {

        Objects.requireNonNull(userId, "User is required");
        Objects.requireNonNull(accountId, "Account is required");
        Objects.requireNonNull(date, "Date is required");

        if (date.isAfter(LocalDate.now(clock))) {
            throw new InvalidRequestException("Balance date cannot be in the future");
        }

        return transactionRepository.findConfirmedAccountBalance(userId, accountId, date)
                .map(balance -> new AccountBalance(
                        accountId, date, balance.getAmount(), balance.getCurrency()))
                .orElseThrow(() -> new ResourceNotFoundException("Account not found"));
    }

    // ==========================================
    // TRANSACTION HISTORY
    // ==========================================

    // startDate is inclusive and endDate exclusive. The snapshot keeps one page
    // consistent with its total. Rows inserted between two calls can still make
    // a transaction repeat or be skipped across pages.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page<Transaction> getTransactionHistory(
            UUID userId,
            UUID accountId,
            LocalDate startDate,
            LocalDate endDate,
            int page,
            int size
    ) {

        Objects.requireNonNull(startDate, "Start date is required");
        Objects.requireNonNull(endDate, "End date is required");

        if (!startDate.isBefore(endDate)) {
            throw new InvalidRequestException("Start date must be before end date");
        }

        PageRequest request = ServiceRequests.page(page, size);

        // The query alone would return an empty page for a foreign account.
        getAccount(userId, accountId);

        return transactionRepository.findAccountHistory(
                userId, accountId, startDate, endDate, request
        );
    }
}
