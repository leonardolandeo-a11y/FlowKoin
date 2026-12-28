-- ==========================================
-- FLOWKOIN
-- V12: Registration attempts
-- PostgreSQL 17
-- ==========================================

CREATE TABLE registration_attempts (
    id BIGINT GENERATED ALWAYS AS IDENTITY,
    ip_address VARCHAR(64) NOT NULL,
    attempted_at TIMESTAMPTZ(6) NOT NULL,

    CONSTRAINT registration_attempts_pk
        PRIMARY KEY (id)
);

CREATE INDEX idx_registration_attempts_ip
    ON registration_attempts (ip_address, attempted_at);

CREATE INDEX idx_registration_attempts_time
    ON registration_attempts (attempted_at);
