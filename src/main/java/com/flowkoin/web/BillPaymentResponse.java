package com.flowkoin.web;

import com.flowkoin.model.billing.BillPayment;

import java.util.UUID;

/** The transaction holds the money and its status, and is what can be reversed. */
record BillPaymentResponse(UUID id, UUID billId, TransactionResponse transaction) {

    static BillPaymentResponse from(BillPayment payment) {
        return new BillPaymentResponse(
                payment.getId(), payment.getBill().getId(),
                TransactionResponse.from(payment.getTransaction())
        );
    }
}
