package com.flowkoin.exception;

/** A rejected value whose message is written for the client. */
public class InvalidRequestException extends IllegalArgumentException {

    public InvalidRequestException(String message) {
        super(message);
    }
}
