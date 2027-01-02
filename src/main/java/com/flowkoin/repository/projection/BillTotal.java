package com.flowkoin.repository.projection;

import java.math.BigDecimal;

public interface BillTotal {
    String getCurrency();

    BigDecimal getOutstanding();

    BigDecimal getPayable();

    BigDecimal getOverdue();

    long getOutstandingCount();

    long getOverdueCount();
}
