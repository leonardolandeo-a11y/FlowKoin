package com.flowkoin.exception;

/** The current status of the transaction does not allow the operation. */
public class InvalidTransitionException extends IllegalStateException {

    public InvalidTransitionException(String message) {
        super(message);
    }
}
