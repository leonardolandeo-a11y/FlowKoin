-- ==========================================
-- FLOWKOIN
-- V5: Transaction lifecycle and audit metadata
-- PostgreSQL 17
-- ==========================================

SET LOCAL lock_timeout = '5s';

-- ==========================================
-- 1. AUDIT COLUMNS
-- ==========================================

ALTER TABLE transactions
    ADD COLUMN confirmed_at TIMESTAMPTZ(6),
    ADD COLUMN cancelled_at TIMESTAMPTZ(6),
    ADD COLUMN cancellation_reason VARCHAR(500),
    ADD COLUMN reversed_at TIMESTAMPTZ(6),
    ADD COLUMN reversal_reason VARCHAR(500),
    ADD COLUMN legacy_audit BOOLEAN NOT NULL DEFAULT FALSE;

-- ==========================================
-- 2. LEGACY RECORDS
-- ==========================================
-- The real transition times of existing rows are unknown.
-- They are marked as such instead of being invented.

UPDATE transactions
SET legacy_audit = TRUE
WHERE status <> 'PENDING';

-- ==========================================
-- 3. TRANSACTION STATUS
-- ==========================================

ALTER TABLE transactions
    DROP CONSTRAINT chk_transactions_status,
    ADD CONSTRAINT chk_transactions_status
        CHECK (
            status IN ('PENDING', 'CONFIRMED', 'CANCELLED', 'REVERSED')
        );

-- ==========================================
-- 4. LIFECYCLE CONSISTENCY
-- ==========================================

ALTER TABLE transactions
    ADD CONSTRAINT chk_transaction_lifecycle
        CHECK (
            (
                status = 'PENDING'
                AND confirmed_at IS NULL
                AND cancelled_at IS NULL
                AND cancellation_reason IS NULL
                AND reversed_at IS NULL
                AND reversal_reason IS NULL
            )
            OR (
                status = 'CONFIRMED'
                AND (confirmed_at IS NOT NULL OR legacy_audit)
                AND cancelled_at IS NULL
                AND cancellation_reason IS NULL
                AND reversed_at IS NULL
                AND reversal_reason IS NULL
            )
            OR (
                status = 'CANCELLED'
                AND confirmed_at IS NULL
                AND cancelled_at IS NOT NULL
                AND cancellation_reason IS NOT NULL
                AND BTRIM(cancellation_reason) <> ''
                AND reversed_at IS NULL
                AND reversal_reason IS NULL
            )
            OR (
                status = 'REVERSED'
                AND (confirmed_at IS NOT NULL OR legacy_audit)
                AND cancelled_at IS NULL
                AND cancellation_reason IS NULL
                AND (
                    (
                        reversed_at IS NOT NULL
                        AND reversal_reason IS NOT NULL
                        AND BTRIM(reversal_reason) <> ''
                    )
                    OR (
                        legacy_audit
                        AND reversed_at IS NULL
                        AND reversal_reason IS NULL
                    )
                )
            )
        );
