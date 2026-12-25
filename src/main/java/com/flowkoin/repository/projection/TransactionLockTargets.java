package com.flowkoin.repository.projection;

import java.util.UUID;

public interface TransactionLockTargets {
    UUID getAccountId();
    UUID getDestinationAccountId();

}
