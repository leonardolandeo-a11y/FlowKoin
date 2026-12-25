package com.flowkoin.model.transaction;

public enum TransactionStatus {
    PENDING,
    CONFIRMED,
    CANCELLED,
    REVERSED;

    // CANCELLED and REVERSED are terminal.
    public boolean canTransitionTo(TransactionStatus target) {
        return switch (this) {
            case PENDING -> target == CONFIRMED || target == CANCELLED;
            case CONFIRMED -> target == REVERSED;
            case CANCELLED, REVERSED -> false;
        };
    }
}
