-- ==========================================
-- FLOWKOIN
-- V9: Bill cancellation and bills by user
-- PostgreSQL 17
-- ==========================================

SET LOCAL lock_timeout = '5s';

-- ==========================================
-- 1. CANCELLATION
-- ==========================================
-- Existing bills remain active: both columns are NULL.

ALTER TABLE bills
    ADD COLUMN cancelled_at TIMESTAMPTZ(6),
    ADD COLUMN cancellation_reason VARCHAR(500),
    ADD CONSTRAINT chk_bill_cancellation
        CHECK (
            (cancelled_at IS NULL AND cancellation_reason IS NULL)
            OR (
                cancelled_at IS NOT NULL
                AND cancellation_reason IS NOT NULL
                AND BTRIM(cancellation_reason) <> ''
            )
        );

-- ==========================================
-- 2. BILLS BY USER AND DUE DATE
-- ==========================================

CREATE INDEX idx_bills_user_due_date
    ON bills (user_id, due_date);
