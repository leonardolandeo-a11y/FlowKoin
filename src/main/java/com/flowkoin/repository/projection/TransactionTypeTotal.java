package com.flowkoin.repository.projection;

import com.flowkoin.model.transaction.TransactionType;

import java.math.BigDecimal;

public interface TransactionTypeTotal {
    TransactionType getType();

    BigDecimal getTotal();
}
