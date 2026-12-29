package com.flowkoin.exception;

/** A bill with confirmed payments cannot be cancelled: reverse them first. */
public class ConfirmedPaymentsException extends IllegalStateException {

    public ConfirmedPaymentsException() {
        super("Bill has confirmed payments");
    }
}
