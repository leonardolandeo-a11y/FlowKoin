package com.flowkoin.service;

import com.flowkoin.model.common.DomainValidation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Client key plus a fingerprint of the normalized request it was used for.
 * A null key means the caller did not ask for idempotency.
 */
record IdempotentRequest(String key, String fingerprint) {

    // Change it whenever the canonical form changes.
    private static final String FORMAT = "v1";

    static IdempotentRequest of(String key, String operation, Object... arguments) {

        if (key == null) {
            return new IdempotentRequest(null, null);
        }

        // Length prefixes keep ("ab", "c") different from ("a", "bc").
        StringBuilder canonical = new StringBuilder(FORMAT);
        append(canonical, operation);

        for (Object argument : arguments) {
            append(canonical, argument);
        }

        return new IdempotentRequest(
                DomainValidation.requiredText(key, "Idempotency key", 100),
                sha256(canonical.toString())
        );
    }

    boolean isIdentified() {
        return key != null;
    }

    private static void append(StringBuilder canonical, Object value) {

        if (value == null) {
            canonical.append("|-");
            return;
        }

        String text = value.toString();
        canonical.append('|').append(text.length()).append(':').append(text);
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
