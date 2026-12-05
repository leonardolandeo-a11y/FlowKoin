
-- ==========================================
-- FLOWKOIN
-- V4: Optimistic concurrency control
-- PostgreSQL 17
-- ==========================================


-- ==========================================
-- 1. USERS
-- ==========================================

ALTER TABLE users
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;


-- ==========================================
-- 2. ACCOUNTS
-- ==========================================

ALTER TABLE accounts
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;


-- ==========================================
-- 3. CATEGORIES
-- ==========================================

ALTER TABLE categories
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;


-- ==========================================
-- 4. TRANSACTIONS
-- ==========================================

ALTER TABLE transactions
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;


-- ==========================================
-- 5. BILLS
-- ==========================================

ALTER TABLE bills
    ADD COLUMN version BIGINT NOT NULL DEFAULT 0;
