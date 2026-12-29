package com.flowkoin.exception;

/** Money can only move between active accounts. */
public class InactiveAccountException extends IllegalStateException {

    public InactiveAccountException(String message) {
        super(message);
    }
}
