package com.flowkoin.exception;

import java.time.Duration;

public class TooManyLoginAttemptsException extends RuntimeException {

    private final Duration retryAfter;

    public TooManyLoginAttemptsException(Duration retryAfter) {
        super("Too many login attempts, try again later");
        this.retryAfter = retryAfter;
    }

    /** Upper bound: the oldest attempt may leave the window sooner. */
    public Duration retryAfter() {
        return retryAfter;
    }
}
