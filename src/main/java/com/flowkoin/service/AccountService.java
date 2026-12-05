package com.flowkoin.service;

import com.flowkoin.model.account.Account;
import com.flowkoin.repository.AccountRepository;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.UUID;

@Service
public class AccountService {
    private final AccountRepository accountRepository;
    public AccountService(
            AccountRepository accountRepository
    ) {

        this.accountRepository = accountRepository;
    }


    // ==========================================
    // OPTIMISTIC ACCOUNT UPDATE
    // ==========================================
    @Transactional
    public Long renameAccount(
            UUID userId,
            UUID accountId,
            String name,
            Long expectedVersion
    ){
        Objects.requireNonNull(
                userId,
                "User is required"
        );

        Objects.requireNonNull(
                accountId,
                "Account is required"
        );

        Objects.requireNonNull(
                expectedVersion,
                "Account version is required"
        );
        // 1. Retrieve account with ownership validation.
        Account account = accountRepository.findByIdAndUser_Id(accountId, userId)
                .orElseThrow(()-> new NoSuchElementException("Account not found"));
        // 2. Reject stale client data.
        if (!Objects.equals(account.getVersion(),expectedVersion)){
            throw new ObjectOptimisticLockingFailureException(Account.class, accountId);
        }
        // 3. Apply validated domain operation.
        account.rename(name);
        // 4. Synchronize changes with PostgreSQL.
        accountRepository.flush();

        // 5. Return the resulting version.
        return account.getVersion();
    }
}
