package com.flowkoin.exception;

/** A cancelled bill accepts no payments or changes. */
public class CancelledBillException extends IllegalStateException {

    public CancelledBillException() {
        super("Bill is cancelled");
    }
}
