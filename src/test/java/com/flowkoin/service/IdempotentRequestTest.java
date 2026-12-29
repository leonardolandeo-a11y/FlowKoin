package com.flowkoin.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class IdempotentRequestTest {

    private static String fingerprint(String operation, Object... arguments) {
        return IdempotentRequest.of("key", operation, arguments).fingerprint();
    }

    @Test
    void shouldBeStableForEqualRequests() {
        assertEquals(fingerprint("EXPENSE", "a", null), fingerprint("EXPENSE", "a", null));
        assertTrue(fingerprint("EXPENSE", "a").matches("[0-9a-f]{64}"));
    }

    @Test
    void shouldDistinguishOperationsArgumentsAndBoundaries() {
        assertNotEquals(fingerprint("EXPENSE", "a"), fingerprint("INCOME", "a"));
        assertNotEquals(fingerprint("X", "ab", "c"), fingerprint("X", "a", "bc"));
        assertNotEquals(fingerprint("X", "a", null), fingerprint("X", null, "a"));
        assertNotEquals(fingerprint("X", (Object) null), fingerprint("X", "-"));
        assertNotEquals(fingerprint("X", "a|1:b"), fingerprint("X", "a", "b"));
    }

    // Stored rows depend on it: another value would turn their retries into conflicts.
    @Test
    void shouldKeepStoredFormat() {
        assertEquals("abfe9d793a067979636241b7cb80a6eae111a6274626b886e126748ba37c29ae",
                fingerprint("EXPENSE", "00000000-0000-0000-0000-000000000001", null,
                        "100.0000", "2026-12-05", "Lunch", "CONFIRMED"));
    }

    @Test
    void shouldValidateKey() {
        assertFalse(IdempotentRequest.of(null, "X").isIdentified());
        assertThrows(IllegalArgumentException.class, () -> IdempotentRequest.of(" ", "X"));
        assertThrows(IllegalArgumentException.class, () -> IdempotentRequest.of("k".repeat(101), "X"));
    }
}
