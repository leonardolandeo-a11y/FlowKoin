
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

    private BillOverpaymentException(String message) {
        super(message);
    }

    public static BillOverpaymentException totalBelowPaid(
            BigDecimal total,
            BigDecimal paid
    ) {
        return new BillOverpaymentException(
                "Requested total: " + total
                        + ", amount already paid: " + paid
        );
    }
}
