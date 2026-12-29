package com.flowkoin.web;

import com.flowkoin.service.AuthenticatedUser;
import com.flowkoin.service.BillPaymentService;
import com.flowkoin.service.BillService;
import com.flowkoin.service.RegisteredPayment;
import com.flowkoin.web.BillRequests.Cancellation;
import com.flowkoin.web.BillRequests.Creation;
import com.flowkoin.web.BillRequests.Details;
import com.flowkoin.web.BillRequests.Payment;
import com.flowkoin.web.BillRequests.TotalAmount;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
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
import java.util.UUID;

/** The contract is described in docs/adr/0008-bill-api.md. */
@Tag(name = "Bills")
@RestController
@RequestMapping("/api/bills")
class BillController {

    private final BillService billService;
    private final BillPaymentService billPaymentService;

    BillController(BillService billService, BillPaymentService billPaymentService) {
        this.billService = billService;
        this.billPaymentService = billPaymentService;
    }

    // ==========================================
    // BILLS
    // ==========================================

    @Operation(operationId = "createBill", summary = "Create a bill. Repeating it creates another one",
            description = "If the response is lost, list the bills before trying again. "
                    + "A duplicate can be cancelled but not deleted.")
    @PostMapping
    ResponseEntity<BillResponse> create(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody Creation body
    ) {
        BillResponse created = BillResponse.from(billService.createBill(
                user.userId(), body.name(), body.description(), body.totalAmount(),
                body.currency(), body.dueDate()
        ));
        return ResponseEntity.created(URI.create("/api/bills/" + created.id())).body(created);
    }

    @Operation(operationId = "listBills", summary = "List the bills of the user, newest first",
            description = "Includes cancelled bills.")
    @GetMapping
    PageResponse<BillResponse> list(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "0")
            @Min(0) @Max(PageResponse.MAX_PAGE) int page,
            @RequestParam(defaultValue = PageResponse.DEFAULT_SIZE)
            @Min(1) @Max(PageResponse.MAX_SIZE) int size
    ) {
        return PageResponse.of(
                billService.listBills(user.userId(), page, size), BillResponse::from);
    }

    @Operation(operationId = "listOverdueBills",
            summary = "List the bills due before today with an outstanding amount, oldest first",
            description = "Payments dated in the future do not count yet, so nothing may be left to pay.")
    @GetMapping("/overdue")
    PageResponse<BillResponse> overdue(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "0")
            @Min(0) @Max(PageResponse.MAX_PAGE) int page,
            @RequestParam(defaultValue = PageResponse.DEFAULT_SIZE)
            @Min(1) @Max(PageResponse.MAX_SIZE) int size
    ) {
        return PageResponse.of(
                billService.listOverdueBills(user.userId(), page, size), BillResponse::from);
    }

    @Operation(operationId = "getBill", summary = "Get a bill")
    @GetMapping("/{billId}")
    BillResponse get(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID billId
    ) {
        return BillResponse.from(billService.getBill(user.userId(), billId));
    }

    @Operation(operationId = "getBillAmounts", summary = "Get what is owed today and what can still be paid",
            description = "`outstandingAmount` ignores confirmed payments dated after `date`; "
                    + "`payableAmount` counts them. Both are zero for a cancelled bill.")
    @GetMapping("/{billId}/amounts")
    BillAmountsResponse amounts(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID billId
    ) {
        return BillAmountsResponse.from(billService.getAmounts(user.userId(), billId));
    }

    // ==========================================
    // CHANGES
    // ==========================================

    @Operation(operationId = "updateBill", summary = "Change the name, description and due date of a bill")
    @Problems({ProblemType.STALE_VERSION, ProblemType.CANCELLED_BILL})
    @PutMapping("/{billId}")
    BillResponse update(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID billId,
            @Valid @RequestBody Details body
    ) {
        return BillResponse.from(billService.updateDetails(
                user.userId(), billId, body.name(), body.description(), body.dueDate(), body.version()));
    }

    @Operation(operationId = "changeBillTotalAmount",
            summary = "Change the total of a bill, down to what is already paid")
    @Problems({ProblemType.STALE_VERSION, ProblemType.CANCELLED_BILL, ProblemType.TOTAL_BELOW_PAID})
    @PutMapping("/{billId}/total-amount")
    BillResponse changeTotalAmount(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID billId,
            @Valid @RequestBody TotalAmount body
    ) {
        return BillResponse.from(billService.changeTotalAmount(
                user.userId(), billId, body.totalAmount(), body.version()));
    }

    @Operation(operationId = "cancelBill", summary = "Cancel a bill without confirmed payments. It is final")
    @Problems({ProblemType.STALE_VERSION, ProblemType.CANCELLED_BILL, ProblemType.CONFIRMED_PAYMENTS})
    @PostMapping("/{billId}/cancel")
    BillResponse cancel(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID billId,
            @Valid @RequestBody Cancellation body
    ) {
        return BillResponse.from(billService.cancelBill(
                user.userId(), billId, body.reason(), body.version()));
    }

    // ==========================================
    // PAYMENTS
    // ==========================================

    @Operation(operationId = "payBill", summary = "Register a full or partial payment of a bill",
            description = "It is a financial record: it does not move money at any bank. One dated in the future "
                    + "is confirmed at once and nothing runs on that date. To undo it, reverse its transaction.")
    @Problems({ProblemType.BILL_OVERPAYMENT, ProblemType.CANCELLED_BILL,
            ProblemType.INSUFFICIENT_FUNDS, ProblemType.INACTIVE_ACCOUNT})
    @PostMapping("/{billId}/payments")
    ResponseEntity<BillPaymentResponse> pay(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID billId,
            @RequestHeader(IdempotencyKey.HEADER)
            @Pattern(regexp = IdempotencyKey.FORMAT, message = IdempotencyKey.MESSAGE) String idempotencyKey,
            @Valid @RequestBody Payment body
    ) {
        RegisteredPayment result = billPaymentService.registerPayment(
                user.userId(), billId, body.accountId(), body.amount(), body.paymentDate(), idempotencyKey);
        BillPaymentResponse payment = BillPaymentResponse.from(result.payment());

        // The identifier of the payment, not that of its transaction.
        return result.replayed()
                ? ResponseEntity.ok(payment)
                : ResponseEntity.created(URI.create(
                        "/api/bills/" + billId + "/payments/" + payment.id())).body(payment);
    }

    @Operation(operationId = "listBillPayments", summary = "List the payments of a bill, latest date first",
            description = "Includes reversed payments; `transaction.status` tells them apart.")
    @GetMapping("/{billId}/payments")
    PageResponse<BillPaymentResponse> payments(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID billId,
            @RequestParam(defaultValue = "0")
            @Min(0) @Max(PageResponse.MAX_PAGE) int page,
            @RequestParam(defaultValue = PageResponse.DEFAULT_SIZE)
            @Min(1) @Max(PageResponse.MAX_SIZE) int size
    ) {
        return PageResponse.of(
                billService.getPaymentHistory(user.userId(), billId, page, size),
                BillPaymentResponse::from);
    }

    @Operation(operationId = "getBillPayment", summary = "Get a payment of a bill")
    @GetMapping("/{billId}/payments/{paymentId}")
    BillPaymentResponse payment(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable UUID billId,
            @PathVariable UUID paymentId
    ) {
        return BillPaymentResponse.from(billService.getPayment(user.userId(), billId, paymentId));
    }
}
