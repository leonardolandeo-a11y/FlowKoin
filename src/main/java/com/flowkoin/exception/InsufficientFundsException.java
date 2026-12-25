package com.flowkoin.exception;

import java.math.BigDecimal;

public class InsufficientFundsException extends RuntimeException {

    public InsufficientFundsException(
            BigDecimal requested,
            BigDecimal available
    ) {

        super(
                "Requested amount: " + requested
                        + ", available balance: " + available
        );
    }
}
