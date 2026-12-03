
-- ==========================================
-- FLOWKOIN
-- V2: Financial integrity constraints
-- PostgreSQL 17
-- ==========================================


-- ==========================================
-- 1. TRANSACTION AMOUNT
-- ==========================================

ALTER TABLE transactions
    ADD CONSTRAINT chk_transaction_amount
    CHECK (
        amount > 0
        AND amount <> 'NaN'::numeric
    );


-- ==========================================
-- 2. BILL TOTAL AMOUNT
-- ==========================================

ALTER TABLE bills
    ADD CONSTRAINT chk_bill_total_amount
    CHECK (
        total_amount > 0
        AND total_amount <> 'NaN'::numeric
    );


-- ==========================================
-- 3. ACCOUNT OPENING BALANCE
-- ==========================================

ALTER TABLE accounts
    ADD CONSTRAINT chk_account_opening_balance
    CHECK (
        opening_balance <> 'NaN'::numeric
    );


-- ==========================================
-- 4. TRANSACTION STRUCTURE
-- ==========================================

ALTER TABLE transactions
    ADD CONSTRAINT chk_transaction_structure
    CHECK (
        (
            type = 'TRANSFER'
            AND destination_account_id IS NOT NULL
            AND destination_account_id <> account_id
            AND category_id IS NULL
        )
        OR
        (
            type IN ('INCOME', 'EXPENSE')
            AND destination_account_id IS NULL
        )
    );
