
package com.flowkoin.exception;

import java.math.BigDecimal;

public class BillOverpaymentException extends RuntimeException {

    public BillOverpaymentException(
            BigDecimal requested,
            BigDecimal remaining
    ) {

        super(
                "Requested payment: " + requested
                        + ", remaining bill amount: " + remaining
        );
    }
}
