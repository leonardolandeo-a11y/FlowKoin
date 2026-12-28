package com.flowkoin.web;

import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/** A session stops working as soon as the credentials or the user behind it change. */
class SessionRevocationTest extends AuthenticationHttpTest {

    @MockitoSpyBean
    private PasswordEncoder passwordEncoder;

    @Test
    void shouldRejectSessionWithOutdatedCredentials() throws Exception {
        Client client = loggedIn();

        // As if the password changed and the old session had survived the cleanup.
        jdbcTemplate.update("UPDATE users SET credential_version = credential_version + 1");

        assertEquals(401, client.me());
        assertEquals(0, count("spring_session"));
    }

    @Test
    void shouldRejectLoginThatVerifiedTheOldPasswordDuringAChange() throws Exception {

        Client owner = loggedIn();
        Client slow = client();
        slow.me();

        CountDownLatch verified = new CountDownLatch(1);
        CountDownLatch changed = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);

        // Holds the first password check, after it succeeded, until the change commits.
        doAnswer(invocation -> {
            Object matches = invocation.callRealMethod();
            if (first.getAndSet(false)) {
                verified.countDown();
                assertTrue(changed.await(10, TimeUnit.SECONDS));
            }
            return matches;
        }).when(passwordEncoder).matches(any(), any());

        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {

            Future<Integer> login = executor.submit(() -> slow.login(email, PASSWORD));
            assertTrue(verified.await(10, TimeUnit.SECONDS));

            assertEquals(204, owner.changePassword(PASSWORD, NEW_PASSWORD));
            changed.countDown();

            assertEquals(401, login.get(10, TimeUnit.SECONDS));
        }

        assertNull(slow.session);
        assertEquals(1, count("spring_session"));
        assertEquals(200, owner.me());
    }

    @Test
    void shouldRejectSessionOfInactiveUser() throws Exception {
        Client client = loggedIn();

        jdbcTemplate.update("UPDATE users SET active = FALSE");

        assertEquals(401, client.me());
        // The stale cookie does not get in the way of a new login.
        jdbcTemplate.update("UPDATE users SET active = TRUE");
        assertEquals(200, client.login(email, PASSWORD));
        assertEquals(200, client.me());
    }

    @Test
    void shouldNotRestoreSessionsWhenReactivated() throws Exception {
        Client client = loggedIn();

        // No request arrives while the user is inactive.
        jdbcTemplate.update("UPDATE users SET active = FALSE");
        jdbcTemplate.update("UPDATE users SET active = TRUE");

        assertEquals(401, client.me());
        assertEquals(200, loggedIn().me());
    }

    @Test
    void shouldNotReactivateUserWhenPasswordChangeOverlapsDeactivation() throws Exception {
        Client client = loggedIn();

        // Deactivates after the change has loaded the user and before it saves.
        doAnswer(invocation -> {
            Object matches = invocation.callRealMethod();
            jdbcTemplate.update("UPDATE users SET active = FALSE");
            return matches;
        }).when(passwordEncoder).matches(any(), any());

        assertEquals(409, client.changePassword(PASSWORD, NEW_PASSWORD));
        assertEquals(Boolean.FALSE,
                jdbcTemplate.queryForObject("SELECT active FROM users", Boolean.class));
    }

    @Test
    void shouldEndSessionAfterItsMaximumLifetime() throws Exception {
        Client client = loggedIn();

        age(Duration.ofHours(11));
        assertEquals(200, client.me());

        age(Duration.ofHours(1));
        assertEquals(401, client.me());
        assertEquals(0, count("spring_session"));
    }

    @Test
    void shouldEndSessionAfterThirtyIdleMinutes() throws Exception {
        Client client = loggedIn();

        jdbcTemplate.update("UPDATE spring_session SET last_access_time = last_access_time - ?",
                Duration.ofMinutes(31).toMillis());

        assertEquals(401, client.me());
    }

    private void age(Duration duration) {
        jdbcTemplate.update("UPDATE spring_session SET creation_time = creation_time - ?",
                duration.toMillis());
    }
}
