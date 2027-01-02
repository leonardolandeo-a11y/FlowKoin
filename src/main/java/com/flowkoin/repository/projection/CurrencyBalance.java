package com.flowkoin.repository.projection;

import java.math.BigDecimal;

public interface CurrencyBalance {
    String getCurrency();

    BigDecimal getActive();

    BigDecimal getInactive();

    default BigDecimal getTotal() {
        return getActive().add(getInactive());
    }
}
