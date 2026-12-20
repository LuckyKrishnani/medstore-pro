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
