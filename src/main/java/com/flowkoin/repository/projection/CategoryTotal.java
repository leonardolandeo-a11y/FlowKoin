package com.flowkoin.repository.projection;

import com.flowkoin.model.transaction.TransactionType;

import java.math.BigDecimal;
import java.util.UUID;

/** The ID and the name are null for transactions without a category. */
public interface CategoryTotal {
    String getCurrency();

    TransactionType getType();

    UUID getCategoryId();

    String getCategoryName();

    BigDecimal getAmount();

    long getTransactionCount();
}
