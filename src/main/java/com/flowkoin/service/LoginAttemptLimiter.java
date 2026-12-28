package com.flowkoin.service;

import com.flowkoin.exception.TooManyLoginAttemptsException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.HexFormat;

@Component
class LoginAttemptLimiter {

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final SecurityProperties.Login limits;

    LoginAttemptLimiter(JdbcTemplate jdbcTemplate, Clock clock, SecurityProperties properties) {
        this.limits = properties.login();
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    // Call before checking the password. Recording the attempt first means that
    // parallel guesses are counted even while none of them has finished.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void start(String email, String ipAddress) {

        OffsetDateTime now = OffsetDateTime.now(clock);
        OffsetDateTime cutoff = now.minus(limits.window());
        String emailHash = sha256(email);

        // Released on commit, before the slow password check.
        jdbcTemplate.query(
                "SELECT pg_advisory_xact_lock(hashtextextended(?, 1))",
                (RowCallbackHandler) row -> { },
                ipAddress
        );

        boolean allowed = Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*) < ?
                    AND COUNT(*) FILTER (WHERE email_hash = ?) < ?
                FROM login_attempts
                WHERE ip_address = ?
                    AND attempted_at > ?
                """,
                Boolean.class,
                limits.maxPerIp(), emailHash, limits.maxPerEmailAndIp(), ipAddress, cutoff
        ));

        if (!allowed) {
            throw new TooManyLoginAttemptsException(limits.window());
        }

        jdbcTemplate.update(
                "INSERT INTO login_attempts (email_hash, ip_address, attempted_at) VALUES (?, ?, ?)",
                emailHash, ipAddress, now
        );

        deleteExpired(cutoff);
    }

    @Transactional
    public void succeed(String email, String ipAddress) {
        jdbcTemplate.update(
                "DELETE FROM login_attempts WHERE email_hash = ? AND ip_address = ?",
                sha256(email), ipAddress
        );
    }

    // Without this, rows would stay for as long as nobody logs in.
    @Scheduled(fixedDelayString = "${flowkoin.security.attempt-cleanup-interval}")
    public void purgeExpired() {
        jdbcTemplate.update("DELETE FROM login_attempts WHERE attempted_at <= ?",
                OffsetDateTime.now(clock).minus(limits.window()));
    }

    // A small batch per login keeps the table bounded without a scheduled job.
    private void deleteExpired(OffsetDateTime cutoff) {
        jdbcTemplate.update(
                """
                DELETE FROM login_attempts
                WHERE id IN (
                    SELECT id FROM login_attempts
                    WHERE attempted_at <= ?
                    ORDER BY attempted_at
                    LIMIT 100
                    FOR UPDATE SKIP LOCKED
                )
                """,
                cutoff
        );
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256")
                            .digest(value.getBytes(StandardCharsets.UTF_8))
            );
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required", exception);
        }
    }
}
