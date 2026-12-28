package com.flowkoin.web;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.*;

/** Expired rows hold IP addresses, so they go even when nobody logs in or registers. */
@TestPropertySource(properties = "flowkoin.security.attempt-cleanup-interval=200ms")
class AttemptCleanupTest extends AuthenticationHttpTest {

    @Test
    void shouldPurgeExpiredAttemptsWithoutTraffic() throws Exception {

        jdbcTemplate.update("DELETE FROM registration_attempts");
        jdbcTemplate.update("""
                INSERT INTO registration_attempts (ip_address, attempted_at)
                SELECT '192.0.2.1', NOW() - INTERVAL '2 hours' FROM GENERATE_SERIES(1, 250)
                UNION ALL SELECT '192.0.2.1', NOW()
                """);
        jdbcTemplate.update("""
                INSERT INTO login_attempts (email_hash, ip_address, attempted_at)
                VALUES ('old', '192.0.2.1', NOW() - INTERVAL '1 hour'), ('new', '192.0.2.1', NOW())
                """);

        for (int i = 0; i < 100
                && count("registration_attempts") + count("login_attempts") > 2; i++) {
            Thread.sleep(50);
        }

        assertEquals(1, count("registration_attempts"));
        assertEquals(1, count("login_attempts"));
    }
}
