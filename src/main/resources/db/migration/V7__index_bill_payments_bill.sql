-- ==========================================
-- FLOWKOIN
-- V7: Bill payment lookup by bill
-- PostgreSQL 17
-- ==========================================
-- Not CONCURRENTLY: the table is small and the application
-- migrates on startup, before it serves requests.

SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_bill_payments_bill
    ON bill_payments (bill_id);
