package com.flowkoin.exception;

import java.math.BigDecimal;

/** The new total of a bill is less than its confirmed payments. */
public class TotalBelowPaidException extends RuntimeException {

    public TotalBelowPaidException(BigDecimal total, BigDecimal paid) {
        super("Requested total: " + total + ", amount already paid: " + paid);
    }
}
