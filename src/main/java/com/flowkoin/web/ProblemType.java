package com.flowkoin.web;

import org.springframework.http.HttpStatus;

import java.net.URI;
import java.util.Locale;

/**
 * Errors that need more than their status to tell the client what to do. Shared
 * by the responses and their documentation. The names are part of the contract.
 */
enum ProblemType {

    STALE_VERSION(HttpStatus.CONFLICT),
    PENDING_TRANSACTIONS(HttpStatus.CONFLICT),
    DUPLICATE_CATEGORY(HttpStatus.CONFLICT),
    INSUFFICIENT_FUNDS(HttpStatus.CONFLICT),
    INACTIVE_ACCOUNT(HttpStatus.CONFLICT),
    INVALID_TRANSITION(HttpStatus.CONFLICT),
    BILL_OVERPAYMENT(HttpStatus.CONFLICT),
    CANCELLED_BILL(HttpStatus.CONFLICT),
    TOTAL_BELOW_PAID(HttpStatus.CONFLICT),
    CONFIRMED_PAYMENTS(HttpStatus.CONFLICT),
    IDEMPOTENCY_CONFLICT(HttpStatus.UNPROCESSABLE_CONTENT);

    final HttpStatus status;
    final URI uri;

    ProblemType(HttpStatus status) {
        this.status = status;
        this.uri = URI.create("urn:flowkoin:problem:" + name().toLowerCase(Locale.ROOT).replace('_', '-'));
    }
}
