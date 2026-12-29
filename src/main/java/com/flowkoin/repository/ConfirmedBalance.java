package com.flowkoin.repository;

import java.math.BigDecimal;

public interface ConfirmedBalance {

    BigDecimal getAmount();

    String getCurrency();
}
