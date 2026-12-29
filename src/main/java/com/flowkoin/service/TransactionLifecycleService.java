package com.flowkoin.service;

import com.flowkoin.exception.InactiveAccountException;
import com.flowkoin.exception.InvalidTransitionException;
import com.flowkoin.exception.ResourceNotFoundException;
import com.flowkoin.model.account.Account;
import com.flowkoin.model.billing.Bill;
import com.flowkoin.model.transaction.Transaction;
import com.flowkoin.model.transaction.TransactionStatus;
import com.flowkoin.model.transaction.TransactionType;
import com.flowkoin.repository.BillPaymentRepository;
import com.flowkoin.repository.TransactionRepository;
import com.flowkoin.repository.projection.TransactionLockTargets;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

@Service
public class TransactionLifecycleService {

    private final BillPaymentRepository billPaymentRepository;
    private final TransactionRepository transactionRepository;
    private final FinancialLockManager lockManager;
    private final SpendingPolicy spendingPolicy;
    private final Clock clock;

    TransactionLifecycleService(
            BillPaymentRepository billPaymentRepository,
            TransactionRepository transactionRepository,
            FinancialLockManager lockManager,
            SpendingPolicy spendingPolicy,
            Clock clock
    ) {
        this.billPaymentRepository = billPaymentRepository;
        this.transactionRepository = transactionRepository;
        this.lockManager = lockManager;
        this.spendingPolicy = spendingPolicy;
        this.clock = clock;
    }

    // ==========================================
    // LOCKED FINANCIAL RESOURCES
    // ==========================================

    // bill is null unless the transaction is a bill payment.
    private record LockedTransaction(
            Transaction transaction,
            Map<UUID, Account> accounts,
            Bill bill
    ) {}

    // ==========================================
    // CONFIRM PENDING TRANSACTION
    // ==========================================

    // Confirming applies the movement, so it follows the rules of new spending.
    // Repeating it is a no-op that returns the current version.
    @FinancialOperation
    public Long confirmTransaction(UUID userId, UUID transactionId) {

        LockedTransaction resources = lockResources(userId, transactionId);
        Transaction transaction = resources.transaction();

        if (transaction.getStatus() == TransactionStatus.CONFIRMED) {
            return transaction.getVersion();
        }

        transaction.requireTransitionTo(TransactionStatus.CONFIRMED);

        if (!resources.accounts().values().stream().allMatch(Account::isActive)) {
            throw new InactiveAccountException("Transaction accounts must be active");
        }

        if (resources.bill() != null) {
            spendingPolicy.requirePayable(
                    resources.bill(), transaction.getAmount()
            );
        }

        if (transaction.getType() != TransactionType.INCOME) {
            spendingPolicy.requireFunds(
                    resources.accounts().get(transaction.getAccount().getId()),
                    transaction.getAmount(),
                    transaction.getTransactionDate()
            );
        }

        transaction.confirm(clock.instant());

        return transactionRepository.saveAndFlush(transaction).getVersion();
    }

    // ==========================================
    // CANCEL PENDING TRANSACTION
    // ==========================================

    // Repeating it with the same reason is a no-op.
    @FinancialOperation
    public Long cancelTransaction(UUID userId, UUID transactionId, String reason) {

        String cancellationReason = Transaction.transitionReason(reason);
        Transaction transaction = lockResources(userId, transactionId).transaction();

        if (transaction.getStatus() == TransactionStatus.CANCELLED) {
            requireSameReason(transaction.getCancellationReason(), cancellationReason);
            return transaction.getVersion();
        }

        transaction.cancel(clock.instant(), cancellationReason);

        return transactionRepository.saveAndFlush(transaction).getVersion();
    }

    // ==========================================
    // REVERSE CONFIRMED TRANSACTION
    // ==========================================

    // Corrects an erroneous record, so neither the resulting balance nor an
    // inactive account blocks it. Balances and the bill's outstanding amount
    // follow from the status. Repeating it with the same reason is a no-op.
    @FinancialOperation
    public Long reverseTransaction(UUID userId, UUID transactionId, String reason) {

        String reversalReason = Transaction.transitionReason(reason);
        Transaction transaction = lockResources(userId, transactionId).transaction();

        if (transaction.getStatus() == TransactionStatus.REVERSED) {
            requireSameReason(transaction.getReversalReason(), reversalReason);
            return transaction.getVersion();
        }

        transaction.reverse(clock.instant(), reversalReason);

        return transactionRepository.saveAndFlush(transaction).getVersion();
    }

    private void requireSameReason(String recorded, String requested) {
        if (!requested.equals(recorded)) {
            throw new InvalidTransitionException(
                    "Transaction already changed state with a different reason"
            );
        }
    }

    // ==========================================
    // DISCOVER, LOCK, VERIFY
    // ==========================================

    private LockedTransaction lockResources(UUID userId, UUID transactionId) {

        Objects.requireNonNull(userId, "User is required");
        Objects.requireNonNull(transactionId, "Transaction is required");

        lockManager.begin();

        // 1. Discover identifiers only. Loading the entity here would keep
        //    a stale copy in the persistence context during the lock wait.
        List<UUID> accountIds = findAccountIds(userId, transactionId);
        UUID billId = findBillId(userId, transactionId);

        // 2. Lock in the global order.
        Map<UUID, Account> accounts = lockManager.lockAccounts(userId, accountIds);
        Bill bill = billId == null ? null : lockManager.lockBill(userId, billId);
        Transaction transaction = lockManager.lockTransaction(userId, transactionId);

        // 3. Verify that the locked rows are still the related ones.
        if (!accountIds.equals(findAccountIds(userId, transactionId))
                || !Objects.equals(billId, findBillId(userId, transactionId))) {
            throw new IllegalStateException("Transaction changed while it was being locked");
        }

        return new LockedTransaction(transaction, accounts, bill);
    }

    private List<UUID> findAccountIds(UUID userId, UUID transactionId) {

        TransactionLockTargets targets = transactionRepository
                .findLockTargets(transactionId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Transaction not found"));

        List<UUID> accountIds = new ArrayList<>();
        accountIds.add(targets.getAccountId());

        if (targets.getDestinationAccountId() != null) {
            accountIds.add(targets.getDestinationAccountId());
        }

        return accountIds;
    }

    private UUID findBillId(UUID userId, UUID transactionId) {
        return billPaymentRepository
                .findBillIdByTransactionIdAndUserId(transactionId, userId)
                .orElse(null);
    }
}
