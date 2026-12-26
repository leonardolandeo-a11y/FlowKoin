package com.flowkoin.exception;

public class RegistrationDisabledException extends RuntimeException {

    public RegistrationDisabledException() {
        super("Registration is disabled");
    }
}
