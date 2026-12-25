package com.flowkoin.model.account;

import com.flowkoin.model.user.User;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

class AccountTest {

    private static Account account(AccountType type, String openingBalance) {
        User user = new User("Test", "test@example.com", "hash", "PEN");
        return new Account(user, "Main", type, "BCP", "PEN", new BigDecimal(openingBalance));
    }

    @ParameterizedTest
    @EnumSource(value = AccountType.class, names = {"CASH", "BANK", "WALLET"})
    void shouldRejectNegativeOpeningBalanceWithoutOverdraft(AccountType type) {
        assertThrows(IllegalArgumentException.class, () -> account(type, "-0.0001"));
        assertEquals(0, account(type, "0").getOpeningBalance().signum());
    }

    @Test
    void shouldAllowCreditCardDebtAsOpeningBalance() {
        assertEquals(new BigDecimal("-250.5000"), account(AccountType.CREDIT_CARD, "-250.5").getOpeningBalance());
    }

    @Test
    void shouldUpdateDetailsAtomically() {

        Account account = account(AccountType.BANK, "0");

        assertThrows(IllegalArgumentException.class, () -> account.updateDetails("New", " "));
        assertThrows(IllegalArgumentException.class, () -> account.updateDetails(" ", "New"));
        assertEquals("Main", account.getName());
        assertEquals("BCP", account.getInstitution());

        account.updateDetails(" New ", null);
        assertEquals("New", account.getName());
        assertNull(account.getInstitution());
    }
}
