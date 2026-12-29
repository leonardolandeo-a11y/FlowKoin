package com.flowkoin.web;

import com.flowkoin.service.AccountService;
import com.flowkoin.service.AuthenticatedUser;
import com.flowkoin.web.AccountRequests.Activation;
import com.flowkoin.web.AccountRequests.Creation;
import com.flowkoin.web.AccountRequests.Details;
import jakarta.validation.Valid;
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
import java.util.UUID;

/** The contract is described in docs/adr/0004-rest-api-conventions.md. */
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

    @GetMapping("/{accountId}")
    AccountResponse get(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID accountId
    ) {
        return AccountResponse.from(accountService.getAccount(user.userId(), accountId));
    }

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

    @PostMapping("/{accountId}/deactivate")
    AccountResponse deactivate(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID accountId,
            @Valid @RequestBody Activation body
    ) {
        return AccountResponse.from(
                accountService.deactivateAccount(user.userId(), accountId, body.version()));
    }

    @PostMapping("/{accountId}/reactivate")
    AccountResponse reactivate(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID accountId,
            @Valid @RequestBody Activation body
    ) {
        return AccountResponse.from(
                accountService.reactivateAccount(user.userId(), accountId, body.version()));
    }
}
