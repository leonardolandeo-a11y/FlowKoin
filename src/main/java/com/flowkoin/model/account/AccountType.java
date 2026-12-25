package com.flowkoin.model.account;

public enum AccountType {
    CASH(false),
    BANK(false),
    WALLET(false),
    CREDIT_CARD(true);

    private final boolean overdraftAllowed;

    AccountType(boolean overdraftAllowed) {
        this.overdraftAllowed = overdraftAllowed;
    }

    // Whether new spending may leave the account with a negative balance.
    public boolean isOverdraftAllowed() {
        return overdraftAllowed;
    }
}
