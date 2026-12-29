package com.flowkoin.web;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.flowkoin.service.BillAmounts;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.UUID;

record BillAmountsResponse(
        UUID billId,
        LocalDate date,
        String currency,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalAmount,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal outstandingAmount,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal payableAmount
) {

    static BillAmountsResponse from(BillAmounts amounts) {
        return new BillAmountsResponse(
                amounts.billId(), amounts.date(), amounts.currency(), fourDecimals(amounts.total()),
                fourDecimals(amounts.outstanding()), fourDecimals(amounts.payable())
        );
    }

    // The zero of a cancelled bill has none.
    private static BigDecimal fourDecimals(BigDecimal amount) {
        return amount.setScale(4, RoundingMode.UNNECESSARY);
    }
}
