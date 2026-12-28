package com.flowkoin.config;

import com.flowkoin.exception.HashingCapacityExceededException;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class BoundedPasswordEncoderTest {

    private final CountDownLatch entered = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    /** Blocks on "slow" and fails on "broken". */
    private final PasswordEncoder delegate = new PasswordEncoder() {
        @Override
        public String encode(CharSequence password) {
            if (password.toString().equals("broken")) {
                throw new IllegalStateException("broken");
            }
            if (password.toString().equals("slow")) {
                entered.countDown();
                try {
                    release.await();
                } catch (InterruptedException exception) {
                    throw new IllegalStateException(exception);
                }
            }
            return "hash";
        }

        @Override
        public boolean matches(CharSequence password, String hash) {
            return encode(password).equals(hash);
        }
    };

    private final PasswordEncoder encoder =
            new BoundedPasswordEncoder(delegate, 1, Duration.ofMillis(50));

    @Test
    void shouldRejectWorkAboveTheLimit() throws Exception {
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {

            Future<String> running = executor.submit(() -> encoder.encode("slow"));
            assertTrue(entered.await(5, TimeUnit.SECONDS));

            assertThrows(HashingCapacityExceededException.class, () -> encoder.encode("next"));
            assertThrows(HashingCapacityExceededException.class,
                    () -> encoder.matches("next", "hash"));

            release.countDown();
            assertEquals("hash", running.get(5, TimeUnit.SECONDS));
        }
        assertTrue(encoder.matches("next", "hash"));
    }

    @Test
    void shouldFreeThePermitWhenHashingFails() {
        assertThrows(IllegalStateException.class, () -> encoder.encode("broken"));
        assertEquals("hash", encoder.encode("next"));
    }
}
