-- ==========================================
-- FLOWKOIN
-- V6: Idempotent transaction registration
-- PostgreSQL 17
-- ==========================================

SET LOCAL lock_timeout = '5s';

-- NULL keys never conflict, so transactions
-- registered without a key are unaffected.

ALTER TABLE transactions
    ADD COLUMN idempotency_key VARCHAR(100),
    ADD COLUMN request_fingerprint VARCHAR(64),
    ADD CONSTRAINT uk_transactions_user_idempotency_key
        UNIQUE (user_id, idempotency_key),
    ADD CONSTRAINT chk_transaction_idempotency
        CHECK (
            (idempotency_key IS NULL AND request_fingerprint IS NULL)
            OR (
                idempotency_key IS NOT NULL
                AND BTRIM(idempotency_key) <> ''
                AND request_fingerprint IS NOT NULL
                AND request_fingerprint ~ '^[0-9a-f]{64}$'
            )
        );
