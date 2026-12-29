package com.flowkoin.service;

import org.junit.jupiter.api.Test;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.*;

/** Every bill write gives up when another transaction does not finish. */
@TestPropertySource(properties = "flowkoin.financial.lock-timeout=300ms")
class BillLockTimeoutTest extends FinancialIntegrationTest {

    @Test
    void shouldNotWaitForeverForLockedBill() {

        for (Callable<?> change : List.<Callable<?>>of(
                () -> billService.updateDetails(userId, bill, "Late", null, null, 0L),
                () -> billService.changeTotalAmount(userId, bill, BigDecimal.TEN, 0L),
                () -> billService.cancelBill(userId, bill, "Late", 0L),
                () -> payBill(bank, "10", null))) {
            assertGivesUp(() -> lock("bills", bill), change);
        }

        assertEquals(0L, billService.getBill(userId, bill).getVersion());
        assertTransactionCount(0);
    }

    @Test
    void shouldNotWaitForeverForLockedUser() {
        assertGivesUp(() -> lock("users", userId),
                () -> billService.createBill(userId, "Late", null, BigDecimal.TEN, "PEN", null));
    }

    private void assertGivesUp(Runnable first, Callable<?> second) {
        assertInstanceOf(PessimisticLockingFailureException.class, whileOpen(first, second));
    }

    private void lock(String table, UUID id) {
        jdbcTemplate.queryForList("SELECT id FROM " + table + " WHERE id = ? FOR UPDATE", UUID.class, id);
    }
}
