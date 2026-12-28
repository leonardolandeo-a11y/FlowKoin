package com.flowkoin.exception;

import java.time.Duration;

public class TooManyRegistrationsException extends RuntimeException {

    private final Duration retryAfter;

    public TooManyRegistrationsException(Duration retryAfter) {
        super("Too many registrations, try again later");
        this.retryAfter = retryAfter;
    }

    /** Upper bound: the oldest attempt may leave the window sooner. */
    public Duration retryAfter() {
        return retryAfter;
    }
}
