package com.flowkoin.web;

import com.flowkoin.service.AuthenticatedUser;
import com.flowkoin.service.RegisteredTransaction;
import com.flowkoin.service.TransactionLifecycleService;
import com.flowkoin.service.TransactionService;
import com.flowkoin.web.TransactionRequests.Categorization;
import com.flowkoin.web.TransactionRequests.Closing;
import com.flowkoin.web.TransactionRequests.Movement;
import com.flowkoin.web.TransactionRequests.Transfer;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.time.LocalDate;
import java.util.UUID;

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
    private final TransactionLifecycleService lifecycleService;

    TransactionController(
            TransactionService transactionService,
            TransactionLifecycleService lifecycleService
    ) {
        this.transactionService = transactionService;
        this.lifecycleService = lifecycleService;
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

    // ==========================================
    // QUERIES
    // ==========================================

    @GetMapping
    PageResponse<TransactionResponse> list(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam @CalendarDate LocalDate startDate,
            @RequestParam @CalendarDate LocalDate endDate,
            @RequestParam(defaultValue = "0")
            @Min(0) @Max(PageResponse.MAX_PAGE) int page,
            @RequestParam(defaultValue = PageResponse.DEFAULT_SIZE)
            @Min(1) @Max(PageResponse.MAX_SIZE) int size
    ) {
        return PageResponse.of(
                transactionService.getHistory(user.userId(), startDate, endDate, page, size),
                TransactionResponse::from
        );
    }

    @GetMapping("/{transactionId}")
    TransactionResponse get(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID transactionId
    ) {
        return TransactionResponse.from(
                transactionService.getTransaction(user.userId(), transactionId));
    }

    // ==========================================
    // CHANGES
    // ==========================================

    // Transitions need no version: the row is locked and its status decides.
    @PostMapping("/{transactionId}/confirm")
    TransactionResponse confirm(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID transactionId
    ) {
        return TransactionResponse.from(
                lifecycleService.confirmTransaction(user.userId(), transactionId));
    }

    @PostMapping("/{transactionId}/cancel")
    TransactionResponse cancel(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID transactionId,
            @Valid @RequestBody Closing body
    ) {
        return TransactionResponse.from(lifecycleService.cancelTransaction(
                user.userId(), transactionId, body.reason()));
    }

    @PostMapping("/{transactionId}/reverse")
    TransactionResponse reverse(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID transactionId,
            @Valid @RequestBody Closing body
    ) {
        return TransactionResponse.from(lifecycleService.reverseTransaction(
                user.userId(), transactionId, body.reason()));
    }

    @PutMapping("/{transactionId}/category")
    TransactionResponse categorize(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID transactionId,
            @Valid @RequestBody Categorization body
    ) {
        return TransactionResponse.from(transactionService.changeCategory(
                user.userId(), transactionId, body.categoryId(), body.version()));
    }
}
