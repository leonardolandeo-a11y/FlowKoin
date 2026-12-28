package com.flowkoin.config;

import com.flowkoin.exception.HashingCapacityExceededException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Caps the password hashes running at once, so a burst of logins cannot take
 * every core from the rest of the application. The cap is per instance.
 */
class BoundedPasswordEncoder implements PasswordEncoder {

    private static final Logger log = LoggerFactory.getLogger(BoundedPasswordEncoder.class);
    private static final Duration RETRY_AFTER = Duration.ofSeconds(1);

    private final PasswordEncoder delegate;
    private final Semaphore permits;
    private final Duration maxWait;

    BoundedPasswordEncoder(PasswordEncoder delegate, int maxConcurrent, Duration maxWait) {
        this.delegate = delegate;
        this.permits = new Semaphore(maxConcurrent, true);
        this.maxWait = maxWait;
    }

    @Override
    public String encode(CharSequence password) {
        return withPermit(() -> delegate.encode(password));
    }

    @Override
    public boolean matches(CharSequence password, String hash) {
        return withPermit(() -> delegate.matches(password, hash));
    }

    @Override
    public boolean upgradeEncoding(String hash) {
        return delegate.upgradeEncoding(hash);
    }

    private <T> T withPermit(Supplier<T> hashing) {
        try {
            if (!permits.tryAcquire(maxWait.toNanos(), TimeUnit.NANOSECONDS)) {
                log.warn("Password hashing is at capacity; request rejected");
                throw new HashingCapacityExceededException(RETRY_AFTER);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new HashingCapacityExceededException(RETRY_AFTER);
        }

        try {
            return hashing.get();
        } finally {
            permits.release();
        }
    }
}
