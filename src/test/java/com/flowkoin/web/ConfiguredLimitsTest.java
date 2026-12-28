package com.flowkoin.web;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The limits come from configuration. */
@TestPropertySource(properties = {
        "flowkoin.security.session-max-lifetime=1h",
        "flowkoin.security.login.max-per-email-and-ip=2",
        "flowkoin.security.registration.max-per-ip=2",
        "flowkoin.security.max-request-body=1KB"
})
class ConfiguredLimitsTest extends AuthenticationHttpTest {

    @Test
    void shouldApplyLoginLimit() throws Exception {
        assertEquals(401, client().login(email, "wrong password"));
        assertEquals(401, client().login(email, "wrong password"));
        assertEquals(429, client().login(email, PASSWORD));
    }

    @Test
    void shouldApplyRegistrationLimit() throws Exception {
        // The first was the registration done before each test.
        assertEquals(201, client().register(UUID.randomUUID() + "@example.com", PASSWORD));
        assertEquals(429, client().register(UUID.randomUUID() + "@example.com", PASSWORD));
    }

    @Test
    void shouldApplySessionLifetime() throws Exception {
        Client client = loggedIn();

        jdbcTemplate.update("UPDATE spring_session SET creation_time = creation_time - ?",
                Duration.ofHours(1).toMillis());

        assertEquals(401, client.me());
    }

    @Test
    void shouldApplyBodyLimit() throws Exception {
        assertEquals(413, client().post("/api/auth/login", " ".repeat(1025)).getStatus());
    }
}
