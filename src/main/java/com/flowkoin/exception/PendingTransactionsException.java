package com.flowkoin.exception;

public class PendingTransactionsException extends RuntimeException {

    public PendingTransactionsException() {
        super("Account has pending transactions");
    }
}
