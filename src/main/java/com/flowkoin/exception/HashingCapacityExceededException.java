package com.flowkoin.exception;

import java.time.Duration;

public class HashingCapacityExceededException extends RuntimeException {

    private final Duration retryAfter;

    public HashingCapacityExceededException(Duration retryAfter) {
        super("The server is busy, try again shortly");
        this.retryAfter = retryAfter;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
