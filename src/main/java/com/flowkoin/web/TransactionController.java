package com.flowkoin.web;

import com.flowkoin.service.AuthenticatedUser;
import com.flowkoin.service.RegisteredTransaction;
import com.flowkoin.service.TransactionService;
import com.flowkoin.web.TransactionRequests.Movement;
import com.flowkoin.web.TransactionRequests.Transfer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;

/** The contract is described in docs/adr/0006-transaction-api.md. */
@RestController
@RequestMapping("/api/transactions")
class TransactionController {

    private static final String KEY_HEADER = "Idempotency-Key";

    // Spring joins repeated headers with a comma, which this does not allow.
    private static final String KEY_FORMAT = "[A-Za-z0-9_-]{16,100}";
    private static final String KEY_MESSAGE =
            "must be sent once, with 16 to 100 letters, digits, hyphens or underscores";

    private final TransactionService transactionService;

    TransactionController(TransactionService transactionService) {
        this.transactionService = transactionService;
    }

    // ==========================================
    // REGISTRATION
    // ==========================================

    @PostMapping
    ResponseEntity<TransactionResponse> register(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(KEY_HEADER)
            @Pattern(regexp = KEY_FORMAT, message = KEY_MESSAGE) String idempotencyKey,
            @Valid @RequestBody Movement body
    ) {
        return registered(switch (body.type()) {
            case INCOME -> transactionService.registerIncome(
                    user.userId(), body.accountId(), body.categoryId(), body.amount(),
                    body.transactionDate(), body.description(), body.status().toModel(), idempotencyKey);
            case EXPENSE -> transactionService.registerExpense(
                    user.userId(), body.accountId(), body.categoryId(), body.amount(),
                    body.transactionDate(), body.description(), body.status().toModel(), idempotencyKey);
        });
    }

    @PostMapping("/transfers")
    ResponseEntity<TransactionResponse> transfer(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(KEY_HEADER)
            @Pattern(regexp = KEY_FORMAT, message = KEY_MESSAGE) String idempotencyKey,
            @Valid @RequestBody Transfer body
    ) {
        return registered(transactionService.registerTransfer(
                user.userId(), body.accountId(), body.destinationAccountId(), body.amount(),
                body.transactionDate(), body.description(), idempotencyKey));
    }

    // 201 only for the request that created it. A replay shows the current state.
    private static ResponseEntity<TransactionResponse> registered(RegisteredTransaction result) {

        TransactionResponse body = TransactionResponse.from(result.transaction());

        return result.replayed()
                ? ResponseEntity.ok(body)
                : ResponseEntity.created(URI.create("/api/transactions/" + body.id())).body(body);
    }
}
