-- ==========================================
-- FLOWKOIN
-- V10: Sessions and login attempts
-- PostgreSQL 17
-- ==========================================

SET LOCAL lock_timeout = '5s';

-- ==========================================
-- 1. SPRING SESSION
-- ==========================================
-- Structure required by Spring Session JDBC 4.2.
-- principal_name holds the user ID.

CREATE TABLE spring_session (
    primary_id CHAR(36) NOT NULL,
    session_id CHAR(36) NOT NULL,
    creation_time BIGINT NOT NULL,
    last_access_time BIGINT NOT NULL,
    max_inactive_interval INT NOT NULL,
    expiry_time BIGINT NOT NULL,
    principal_name VARCHAR(100),

    CONSTRAINT spring_session_pk
        PRIMARY KEY (primary_id)
);

CREATE UNIQUE INDEX spring_session_ix1
    ON spring_session (session_id);

CREATE INDEX spring_session_ix2
    ON spring_session (expiry_time);

CREATE INDEX spring_session_ix3
    ON spring_session (principal_name);

CREATE TABLE spring_session_attributes (
    session_primary_id CHAR(36) NOT NULL,
    attribute_name VARCHAR(200) NOT NULL,
    attribute_bytes BYTEA NOT NULL,

    CONSTRAINT spring_session_attributes_pk
        PRIMARY KEY (session_primary_id, attribute_name),

    CONSTRAINT spring_session_attributes_fk
        FOREIGN KEY (session_primary_id)
        REFERENCES spring_session (primary_id)
        ON DELETE CASCADE
);

-- ==========================================
-- 2. LOGIN ATTEMPTS
-- ==========================================
-- Attempts in progress or failed. Not linked to users:
-- unknown emails must be counted as well.

CREATE TABLE login_attempts (
    id BIGINT GENERATED ALWAYS AS IDENTITY,
    email_hash VARCHAR(64) NOT NULL,
    ip_address VARCHAR(64) NOT NULL,
    attempted_at TIMESTAMPTZ(6) NOT NULL,

    CONSTRAINT login_attempts_pk
        PRIMARY KEY (id)
);

CREATE INDEX idx_login_attempts_ip
    ON login_attempts (ip_address, attempted_at);

CREATE INDEX idx_login_attempts_time
    ON login_attempts (attempted_at);
