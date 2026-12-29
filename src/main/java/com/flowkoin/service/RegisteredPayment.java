package com.flowkoin.service;

import com.flowkoin.model.billing.BillPayment;

/** Like {@link RegisteredTransaction}, for the payment of a bill. */
public record RegisteredPayment(BillPayment payment, boolean replayed) {}
