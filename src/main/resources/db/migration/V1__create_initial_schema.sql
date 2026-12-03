
-- ==========================================
-- FLOWKOIN
-- V1: Initial database schema
-- PostgreSQL 17
-- ==========================================


-- ==========================================
-- 1. USERS
-- ==========================================

CREATE TABLE users (
    id UUID PRIMARY KEY,

    name VARCHAR(100) NOT NULL,
    email VARCHAR(254) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,

    default_currency VARCHAR(3) NOT NULL,
    active BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ(6) NOT NULL,

    CONSTRAINT uk_users_email
        UNIQUE (email)
);


-- ==========================================
-- 2. ACCOUNTS
-- ==========================================

CREATE TABLE accounts (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,

    name VARCHAR(100) NOT NULL,
    type VARCHAR(20) NOT NULL,
    institution VARCHAR(100),

    currency VARCHAR(3) NOT NULL,
    opening_balance NUMERIC(19,4) NOT NULL,

    is_active BOOLEAN NOT NULL,
    created_at TIMESTAMPTZ(6) NOT NULL,

    CONSTRAINT fk_accounts_user
        FOREIGN KEY (user_id)
        REFERENCES users(id),

    CONSTRAINT chk_accounts_type
        CHECK (
            type IN (
                'CASH',
                'BANK',
                'WALLET',
                'CREDIT_CARD'
            )
        )
);


-- ==========================================
-- 3. CATEGORIES
-- ==========================================

CREATE TABLE categories (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,

    name VARCHAR(100) NOT NULL,
    type VARCHAR(10) NOT NULL,

    is_active BOOLEAN NOT NULL,

    CONSTRAINT fk_categories_user
        FOREIGN KEY (user_id)
        REFERENCES users(id),

    CONSTRAINT chk_categories_type
        CHECK (
            type IN ('INCOME', 'EXPENSE')
        ),

    CONSTRAINT uk_category_user_name_type
        UNIQUE (user_id, name, type)
);


-- ==========================================
-- 4. BILLS
-- ==========================================

CREATE TABLE bills (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL,

    name VARCHAR(100) NOT NULL,
    description TEXT,

    total_amount NUMERIC(19,4) NOT NULL,
    currency VARCHAR(3) NOT NULL,

    due_date DATE,
    created_at TIMESTAMPTZ(6) NOT NULL,

    CONSTRAINT fk_bills_user
        FOREIGN KEY (user_id)
        REFERENCES users(id)
);


-- ==========================================
-- 5. TRANSACTIONS
-- ==========================================

CREATE TABLE transactions (
    id UUID PRIMARY KEY,

    user_id UUID NOT NULL,
    account_id UUID NOT NULL,
    destination_account_id UUID,
    category_id UUID,

    type VARCHAR(10) NOT NULL,
    amount NUMERIC(19,4) NOT NULL,
    currency VARCHAR(3) NOT NULL,

    description TEXT,

    source VARCHAR(20) NOT NULL,
    status VARCHAR(15) NOT NULL,

    transaction_date DATE NOT NULL,
    occurred_at TIMESTAMPTZ(6),
    created_at TIMESTAMPTZ(6) NOT NULL,

    CONSTRAINT fk_transactions_user
        FOREIGN KEY (user_id)
        REFERENCES users(id),

    CONSTRAINT fk_transactions_account
        FOREIGN KEY (account_id)
        REFERENCES accounts(id),

    CONSTRAINT fk_transactions_destination
        FOREIGN KEY (destination_account_id)
        REFERENCES accounts(id),

    CONSTRAINT fk_transactions_category
        FOREIGN KEY (category_id)
        REFERENCES categories(id),

    CONSTRAINT chk_transactions_type
        CHECK (
            type IN (
                'INCOME',
                'EXPENSE',
                'TRANSFER'
            )
        ),

    CONSTRAINT chk_transactions_source
        CHECK (
            source IN (
                'MANUAL',
                'EMAIL',
                'NOTIFICATION',
                'BANK_API',
                'FILE_IMPORT'
            )
        ),

    CONSTRAINT chk_transactions_status
        CHECK (
            status IN (
                'PENDING',
                'CONFIRMED',
                'REVERSED'
            )
        )
);


-- ==========================================
-- 6. BILL PAYMENTS
-- ==========================================

CREATE TABLE bill_payments (
    id UUID PRIMARY KEY,

    user_id UUID NOT NULL,
    bill_id UUID NOT NULL,
    transaction_id UUID NOT NULL,

    currency VARCHAR(3) NOT NULL,

    CONSTRAINT fk_bill_payments_user
        FOREIGN KEY (user_id)
        REFERENCES users(id),

    CONSTRAINT fk_bill_payments_bill
        FOREIGN KEY (bill_id)
        REFERENCES bills(id),

    CONSTRAINT fk_bill_payments_transaction
        FOREIGN KEY (transaction_id)
        REFERENCES transactions(id),

    CONSTRAINT uk_bill_payments_transaction
        UNIQUE (transaction_id)
);


-- ==========================================
-- 7. INDEXES
-- ==========================================

CREATE INDEX idx_transaction_user_date
    ON transactions (user_id, transaction_date);

CREATE INDEX idx_transaction_account_date
    ON transactions (account_id, transaction_date);

CREATE INDEX idx_transaction_destination_date
    ON transactions (
        destination_account_id,
        transaction_date
    );
