package com.flowkoin.repository.projection;

import java.math.BigDecimal;

public interface CashFlowTotal {
    String getCurrency();

    BigDecimal getIncome();

    BigDecimal getExpenses();
}
