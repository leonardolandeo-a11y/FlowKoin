package com.flowkoin.service;

import com.flowkoin.exception.TooManyRegistrationsException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.OffsetDateTime;

/** Counts every attempt, successful or not: each costs a hash and can probe an email. */
@Component
class RegistrationAttemptLimiter {

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final SecurityProperties.Registration limits;

    RegistrationAttemptLimiter(
            JdbcTemplate jdbcTemplate,
            Clock clock,
            SecurityProperties properties
    ) {
        this.limits = properties.registration();
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void start(String ipAddress) {

        OffsetDateTime now = OffsetDateTime.now(clock);
        OffsetDateTime cutoff = now.minus(limits.window());

        // Released on commit, before the password is hashed.
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(hashtextextended(?, 2))",
                (RowCallbackHandler) row -> { },
                ipAddress
        );

        boolean allowed = Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*) < ?
                FROM registration_attempts
                WHERE ip_address = ?
                    AND attempted_at > ?
                """,
                Boolean.class,
                limits.maxPerIp(), ipAddress, cutoff
        ));

        if (!allowed) {
            throw new TooManyRegistrationsException(limits.window());
        }

        jdbcTemplate.update(
                "INSERT INTO registration_attempts (ip_address, attempted_at) VALUES (?, ?)",
                ipAddress, now
        );

        deleteExpired(cutoff);
    }

    // Without this, addresses would be kept for as long as nobody registers.
    @Scheduled(fixedDelayString = "${flowkoin.security.attempt-cleanup-interval}")
    public void purgeExpired() {
        jdbcTemplate.update("DELETE FROM registration_attempts WHERE attempted_at <= ?",
                OffsetDateTime.now(clock).minus(limits.window()));
    }

    // A small batch per registration keeps the table bounded without a scheduled job.
    private void deleteExpired(OffsetDateTime cutoff) {
        jdbcTemplate.update(
                """
                DELETE FROM registration_attempts
                WHERE id IN (
                    SELECT id FROM registration_attempts
                    WHERE attempted_at <= ?
                    ORDER BY attempted_at
                    LIMIT 100
                    FOR UPDATE SKIP LOCKED
                )
                """,
                cutoff
        );
    }
}
