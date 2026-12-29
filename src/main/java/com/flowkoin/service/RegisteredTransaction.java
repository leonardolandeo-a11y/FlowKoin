package com.flowkoin.service;

import com.flowkoin.model.transaction.Transaction;

/**
 * The result of a registration. When replayed, an earlier request with the same
 * key created the transaction, which is returned as it is now.
 */
public record RegisteredTransaction(Transaction transaction, boolean replayed) {}
