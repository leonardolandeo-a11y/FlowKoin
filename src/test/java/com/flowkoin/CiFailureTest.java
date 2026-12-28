package com.flowkoin;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.fail;

class CiFailureTest {

    @Test
    void shouldFail() {
        fail("Deliberate failure to verify CI");
    }
}
