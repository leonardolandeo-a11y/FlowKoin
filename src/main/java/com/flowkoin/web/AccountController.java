package com.flowkoin.web;

import com.flowkoin.service.AccountBalance;
import com.flowkoin.service.AccountService;
import com.flowkoin.service.AuthenticatedUser;
import com.flowkoin.web.AccountRequests.Creation;
import com.flowkoin.web.AccountRequests.Details;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.LocalDate;
import java.util.UUID;

/** The contract is described in docs/adr/0004-rest-api-conventions.md. */
@Tag(name = "Accounts")
@RestController
@RequestMapping("/api/accounts")
class AccountController {

    private final AccountService accountService;

    AccountController(AccountService accountService) {
        this.accountService = accountService;
    }

    // ==========================================
    // ACCOUNTS
    // ==========================================

    // Not idempotent: a repeated request creates a second account.
    @Operation(operationId = "createAccount", summary = "Create an account. Repeating it creates another one")
    @PostMapping
    ResponseEntity<AccountResponse> create(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody Creation body
    ) {
        AccountResponse created = AccountResponse.from(accountService.createAccount(
                user.userId(), body.name(), body.type(), body.institution(),
                body.currency(), body.openingBalance()
        ));

        return ResponseEntity.created(URI.create("/api/accounts/" + created.id())).body(created);
    }

    @Operation(operationId = "listAccounts", summary = "List the accounts of the user")
    @GetMapping
    ListResponse<AccountResponse> list(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "false") boolean includeInactive
    ) {
        return ListResponse.of(
                includeInactive
                        ? accountService.listAccounts(user.userId())
                        : accountService.listActiveAccounts(user.userId()),
                AccountResponse::from
        );
    }

    @Operation(operationId = "getAccount", summary = "Get an account")
    @GetMapping("/{accountId}")
    AccountResponse get(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID accountId
    ) {
        return AccountResponse.from(accountService.getAccount(user.userId(), accountId));
    }

    @Operation(operationId = "updateAccount", summary = "Change the name and institution of an account")
    @Problems(ProblemType.STALE_VERSION)
    @PutMapping("/{accountId}")
    AccountResponse update(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID accountId,
            @Valid @RequestBody Details body
    ) {
        return AccountResponse.from(accountService.updateDetails(
                user.userId(), accountId, body.name(), body.institution(), body.version()
        ));
    }

    @Operation(operationId = "deactivateAccount", summary = "Deactivate an account")
    @Problems({ProblemType.STALE_VERSION, ProblemType.PENDING_TRANSACTIONS})
    @PostMapping("/{accountId}/deactivate")
    AccountResponse deactivate(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID accountId,
            @Valid @RequestBody ActivationRequest body
    ) {
        return AccountResponse.from(
                accountService.deactivateAccount(user.userId(), accountId, body.version()));
    }

    @Operation(operationId = "reactivateAccount", summary = "Reactivate an account")
    @Problems(ProblemType.STALE_VERSION)
    @PostMapping("/{accountId}/reactivate")
    AccountResponse reactivate(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID accountId,
            @Valid @RequestBody ActivationRequest body
    ) {
        return AccountResponse.from(
                accountService.reactivateAccount(user.userId(), accountId, body.version()));
    }

    // ==========================================
    // BALANCE AND HISTORY
    // ==========================================

    // The service decides which day is today.
    @Operation(operationId = "getAccountBalance",
            summary = "Get the balance at the end of a day, today by default")
    @GetMapping("/{accountId}/balance")
    BalanceResponse balance(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID accountId,
            @RequestParam(required = false) @CalendarDate LocalDate date
    ) {
        AccountBalance balance = date == null
                ? accountService.getCurrentBalance(user.userId(), accountId)
                : accountService.getBalanceAt(user.userId(), accountId, date);

        return BalanceResponse.from(balance);
    }

    @Operation(operationId = "listAccountTransactions",
            summary = "List the transactions of an account. `endDate` is exclusive")
    @GetMapping("/{accountId}/transactions")
    PageResponse<TransactionResponse> transactions(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID accountId,
            @RequestParam @CalendarDate LocalDate startDate,
            @RequestParam @CalendarDate LocalDate endDate,
            @RequestParam(defaultValue = "0")
            @Min(0) @Max(PageResponse.MAX_PAGE) int page,
            @RequestParam(defaultValue = PageResponse.DEFAULT_SIZE)
            @Min(1) @Max(PageResponse.MAX_SIZE) int size
    ) {
        return PageResponse.of(
                accountService.getTransactionHistory(
                        user.userId(), accountId, startDate, endDate, page, size
                ),
                TransactionResponse::from
        );
    }
}
