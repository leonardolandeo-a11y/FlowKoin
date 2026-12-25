-- ==========================================
-- FLOWKOIN
-- V8: Category names unique ignoring case
-- PostgreSQL 17
-- ==========================================
-- Fails, without changing any data, if a user already has names
-- of the same type that differ only in case. Rename one and retry.

SET LOCAL lock_timeout = '5s';

CREATE UNIQUE INDEX uk_category_user_lower_name_type
    ON categories (user_id, LOWER(name), type);
