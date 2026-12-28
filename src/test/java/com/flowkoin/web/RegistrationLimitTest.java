package com.flowkoin.web;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RegistrationLimitTest extends AuthenticationHttpTest {

    private static final String ADDRESS = "192.0.2.9";

    @Test
    void shouldLimitRegistrationsFromOneAddress() throws Exception {

        for (int i = 0; i < 5; i++) {
            assertEquals(201, register(ADDRESS));
        }

        assertEquals(429, register(ADDRESS));
        assertEquals(201, register("192.0.2.10"));

        jdbcTemplate.update(
                "UPDATE registration_attempts SET attempted_at = attempted_at - INTERVAL '1 hour'");
        assertEquals(201, register(ADDRESS));
        assertEquals(1, count("registration_attempts"));
    }

    @Test
    void shouldCountParallelRegistrations() throws Exception {

        List<Integer> statuses = inParallel(8, () -> register(ADDRESS));

        assertEquals(5, statuses.stream().filter(status -> status == 201).count());
        assertEquals(3, statuses.stream().filter(status -> status == 429).count());
    }

    // Probing which emails exist is what the limit is for, so failures count too.
    @Test
    void shouldCountRejectedDuplicates() throws Exception {

        for (int i = 0; i < 5; i++) {
            assertEquals(409, new Client(ADDRESS).register(email, PASSWORD));
        }

        assertEquals(429, new Client(ADDRESS).register(email, PASSWORD));
    }

    private int register(String address) throws Exception {
        return new Client(address).register(UUID.randomUUID() + "@example.com", PASSWORD);
    }
}
