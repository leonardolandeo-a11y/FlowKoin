package com.flowkoin.repository.projection;

import java.time.LocalDate;

/** Cash flow of the day or calendar month that starts on a date. */
public interface CashFlowBucket extends CashFlowTotal {
    LocalDate getBucketStart();
}
