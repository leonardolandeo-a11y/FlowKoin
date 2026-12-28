-- ==========================================
-- FLOWKOIN
-- V11: Credential version
-- PostgreSQL 17
-- ==========================================

SET LOCAL lock_timeout = '5s';

-- Starts at 1, so sessions created before this column (read as 0) end.
ALTER TABLE users
    ADD COLUMN credential_version BIGINT NOT NULL DEFAULT 1;
