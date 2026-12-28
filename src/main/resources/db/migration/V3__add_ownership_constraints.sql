
-- ==========================================
-- FLOWKOIN
-- V3: Ownership and currency consistency
-- PostgreSQL 17
-- ==========================================


-- ==========================================
-- 1. COMPOSITE UNIQUE CONSTRAINTS
-- ==========================================

ALTER TABLE accounts
    ADD CONSTRAINT uk_accounts_id_user_currency
    UNIQUE (id, user_id, currency);


ALTER TABLE categories
    ADD CONSTRAINT uk_categories_id_user_type
    UNIQUE (id, user_id, type);


ALTER TABLE bills
    ADD CONSTRAINT uk_bills_id_user_currency
    UNIQUE (id, user_id, currency);


ALTER TABLE transactions
    ADD CONSTRAINT uk_transactions_id_user_currency
    UNIQUE (id, user_id, currency);


-- ==========================================
-- 2. TRANSACTION ACCOUNT OWNERSHIP
-- ==========================================

ALTER TABLE transactions
    DROP CONSTRAINT fk_transactions_account,

    ADD CONSTRAINT fk_transactions_account_owner
    FOREIGN KEY (account_id, user_id, currency)
    REFERENCES accounts (id, user_id, currency);


-- ==========================================
-- 3. TRANSFER DESTINATION OWNERSHIP
-- ==========================================

ALTER TABLE transactions
    DROP CONSTRAINT fk_transactions_destination,

    ADD CONSTRAINT fk_transactions_destination_owner
    FOREIGN KEY (
        destination_account_id,
        user_id,
        currency
    )
    REFERENCES accounts (id, user_id, currency)
    MATCH SIMPLE;


-- ==========================================
-- 4. TRANSACTION CATEGORY COMPATIBILITY
-- ==========================================

ALTER TABLE transactions
    DROP CONSTRAINT fk_transactions_category,

    ADD CONSTRAINT fk_transactions_category_owner_type
    FOREIGN KEY (category_id, user_id, type)
    REFERENCES categories (id, user_id, type)
    MATCH SIMPLE;


-- ==========================================
-- 5. BILL PAYMENT OWNERSHIP
-- ==========================================

ALTER TABLE bill_payments
    DROP CONSTRAINT fk_bill_payments_bill,

    ADD CONSTRAINT fk_bill_payments_bill_owner
    FOREIGN KEY (bill_id, user_id, currency)
    REFERENCES bills (id, user_id, currency);


-- ==========================================
-- 6. PAYMENT TRANSACTION CONSISTENCY
-- ==========================================

ALTER TABLE bill_payments
    DROP CONSTRAINT fk_bill_payments_transaction,

    ADD CONSTRAINT fk_bill_payments_transaction_owner
    FOREIGN KEY (
        transaction_id,
        user_id,
        currency
    )
    REFERENCES transactions (id, user_id, currency);
-- edited
