package com.flowkoin.web;

/** The header that every registration of money requires. */
final class IdempotencyKey {

    static final String HEADER = "Idempotency-Key";

    // Spring joins repeated headers with a comma, which this does not allow.
    static final String FORMAT = "[A-Za-z0-9_-]{16,100}";
    static final String MESSAGE =
            "must be sent once, with 16 to 100 letters, digits, hyphens or underscores";

    private IdempotencyKey() {}
}
