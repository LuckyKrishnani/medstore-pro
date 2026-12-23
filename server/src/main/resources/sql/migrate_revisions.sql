-- ============================================================
--  Revised documents (v2.3.1). Safe to run repeatedly.
--
--  An edited bill is kept with status EDITED and points to its
--  replacement; the status list did not allow that value, so every
--  "Edit Bill" was refused by the database.
-- ============================================================

ALTER TABLE bills MODIFY status ENUM('COMPLETED','CANCELLED','REFUNDED','EDITED') DEFAULT 'COMPLETED';

-- The edited bill's money is reversed with an EDIT_REVERSAL cash-flow line, which the
-- list of entry types did not allow either.
ALTER TABLE cash_flow MODIFY entry_type ENUM('SALE','PURCHASE','EXPENSE','REFUND',
    'ADJUSTMENT','OPENING_BALANCE','HOSPITAL_RECEIPT','HOSPITAL_BOUNCE','EDIT_REVERSAL') NOT NULL;

-- v2.3.2: a hospital invoice can leave any of Pak Size, MFG Comp, Batch No, MFG Date and Exp Date
-- off the printed bill (walk-in customers do not need them): the hidden ones, comma separated.
-- NULL (every existing invoice) = all columns printed, as before.
ALTER TABLE hospital_invoices ADD COLUMN hidden_columns VARCHAR(100) NULL;

-- v2.3.3: the NTN numbers printed on a hospital invoice. NULL (every existing invoice) = the store's
-- NTN from Settings and the hospital's from Hospital Customers; empty = left off this bill.
ALTER TABLE hospital_invoices ADD COLUMN store_ntn VARCHAR(50) NULL;
ALTER TABLE hospital_invoices ADD COLUMN customer_ntn VARCHAR(50) NULL;
