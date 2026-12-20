-- ============================================================
--  Hospital payments: cheque register, allocations across invoices,
--  deductions (tax withheld, penalty, write-off), invoice stages,
--  follow-ups and scanned documents.
--  Safe to run repeatedly (SchemaInitializer skips "already exists" /
--  "duplicate" errors and every data step checks before inserting).
--  After this script SchemaInitializer recomputes every invoice's paid /
--  deducted / written-off amount and every hospital's balance from the
--  allocations (HospitalLedger.recalcAll).
-- ============================================================

CREATE TABLE IF NOT EXISTS hospital_receipts (
    id            BIGINT        PRIMARY KEY AUTO_INCREMENT,
    receipt_no    VARCHAR(30)   UNIQUE NOT NULL,
    customer_id   BIGINT        NOT NULL,
    branch_code   VARCHAR(10)   NOT NULL,
    mode          ENUM('CASH','CHEQUE','BANK_TRANSFER','PAY_ORDER','OTHER') NOT NULL,
    cheque_no     VARCHAR(30),
    bank          VARCHAR(80),
    cheque_date   DATE,
    received_date DATE          NOT NULL,
    deposit_date  DATE,
    cleared_date  DATE,
    amount        DECIMAL(14,2) NOT NULL,
    status        ENUM('RECEIVED','DEPOSITED','CLEARED','BOUNCED','CANCELLED') NOT NULL DEFAULT 'RECEIVED',
    return_memo   VARCHAR(100),
    notes         TEXT,
    created_by    VARCHAR(20),
    created_at    TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_hr_customer FOREIGN KEY (customer_id) REFERENCES hospital_customers(id),
    INDEX idx_hr_branch (branch_code),
    INDEX idx_hr_customer (customer_id),
    INDEX idx_hr_status (status)
);

CREATE TABLE IF NOT EXISTS hospital_allocations (
    id              BIGINT        PRIMARY KEY AUTO_INCREMENT,
    receipt_id      BIGINT        NULL,
    invoice_id      BIGINT        NOT NULL,
    amount          DECIMAL(14,2) NOT NULL DEFAULT 0,
    wht_income      DECIMAL(14,2) NOT NULL DEFAULT 0,
    wht_sales       DECIMAL(14,2) NOT NULL DEFAULT 0,
    penalty         DECIMAL(14,2) NOT NULL DEFAULT 0,
    written_off     DECIMAL(14,2) NOT NULL DEFAULT 0,
    tax_certificate VARCHAR(50),
    note            VARCHAR(200),
    allocated_by    VARCHAR(20),
    allocated_at    TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_ha_receipt FOREIGN KEY (receipt_id) REFERENCES hospital_receipts(id),
    CONSTRAINT fk_ha_invoice FOREIGN KEY (invoice_id) REFERENCES hospital_invoices(id),
    INDEX idx_ha_invoice (invoice_id),
    INDEX idx_ha_receipt (receipt_id)
);

-- Stage changes, follow-up calls, disputes and write-offs of one invoice
CREATE TABLE IF NOT EXISTS hospital_invoice_events (
    id             BIGINT       PRIMARY KEY AUTO_INCREMENT,
    invoice_id     BIGINT       NOT NULL,
    kind           VARCHAR(20)  NOT NULL,
    from_value     VARCHAR(30),
    to_value       VARCHAR(30),
    contact_person VARCHAR(100),
    promise_date   DATE,
    note           VARCHAR(500),
    user_id        VARCHAR(20),
    created_at     TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_hie_invoice FOREIGN KEY (invoice_id) REFERENCES hospital_invoices(id) ON DELETE CASCADE,
    INDEX idx_hie_invoice (invoice_id)
);

-- Scanned challan / receiving note / letters attached to an invoice
CREATE TABLE IF NOT EXISTS hospital_invoice_docs (
    id          BIGINT       PRIMARY KEY AUTO_INCREMENT,
    invoice_id  BIGINT       NOT NULL,
    file_name   VARCHAR(200) NOT NULL,
    size_bytes  INT          NOT NULL,
    content     MEDIUMBLOB   NOT NULL,
    uploaded_by VARCHAR(20),
    uploaded_at TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_hid_invoice FOREIGN KEY (invoice_id) REFERENCES hospital_invoices(id) ON DELETE CASCADE,
    INDEX idx_hid_invoice (invoice_id)
);

-- ── Invoice: documents, stage, deductions ───────────────────
ALTER TABLE hospital_invoices MODIFY status VARCHAR(20) NOT NULL DEFAULT 'DELIVERED';
ALTER TABLE hospital_invoices ADD COLUMN challan_no     VARCHAR(50) NULL;
ALTER TABLE hospital_invoices ADD COLUMN grn_no         VARCHAR(50) NULL;
ALTER TABLE hospital_invoices ADD COLUMN submitted_on   DATE NULL;
ALTER TABLE hospital_invoices ADD COLUMN due_date       DATE NULL;
ALTER TABLE hospital_invoices ADD COLUMN stage          VARCHAR(20) NOT NULL DEFAULT 'DELIVERED';
ALTER TABLE hospital_invoices ADD COLUMN deducted       DECIMAL(12,2) NOT NULL DEFAULT 0;
ALTER TABLE hospital_invoices ADD COLUMN written_off    DECIMAL(12,2) NOT NULL DEFAULT 0;
ALTER TABLE hospital_invoices ADD COLUMN disputed_amount DECIMAL(12,2) NOT NULL DEFAULT 0;
ALTER TABLE hospital_invoices ADD COLUMN dispute_reason VARCHAR(200) NULL;
ALTER TABLE hospital_invoices ADD INDEX idx_hi_customer_date (customer_id, invoice_date);
-- 0 = not yet moved to the allocation ledger (existing rows), 1 = ledger rows (new invoices)
ALTER TABLE hospital_invoices ADD COLUMN ledger_v TINYINT NOT NULL DEFAULT 0;
ALTER TABLE hospital_invoices ALTER COLUMN ledger_v SET DEFAULT 1;

-- Old "ISSUED" invoices are delivered invoices; PARTIAL / PAID are recomputed later
UPDATE hospital_invoices SET status = 'DELIVERED' WHERE status = 'ISSUED';

-- ── Hospital: type, tax withheld by it, on-account credit, bounce warning
ALTER TABLE hospital_customers ADD COLUMN hospital_type  VARCHAR(12) NOT NULL DEFAULT 'PRIVATE';
ALTER TABLE hospital_customers ADD COLUMN wht_rate       DECIMAL(5,2) NULL;
ALTER TABLE hospital_customers ADD COLUMN sales_wht_rate DECIMAL(5,2) NOT NULL DEFAULT 0;
ALTER TABLE hospital_customers ADD COLUMN on_account     DECIMAL(12,2) NOT NULL DEFAULT 0;
ALTER TABLE hospital_customers ADD COLUMN last_bounce_date DATE NULL;

-- ── Cash Flow: hospital receipts are a type of their own ────
ALTER TABLE cash_flow MODIFY entry_type ENUM('SALE','PURCHASE','EXPENSE','REFUND',
    'ADJUSTMENT','OPENING_BALANCE','HOSPITAL_RECEIPT','HOSPITAL_BOUNCE','EDIT_REVERSAL') NOT NULL;

-- ── Old payments: one Cleared receipt + one allocation each ─
INSERT INTO hospital_receipts (receipt_no, customer_id, branch_code, mode, cheque_no, received_date,
                               deposit_date, cleared_date, amount, status, notes, created_by, created_at)
SELECT p.payment_no, p.customer_id,
       COALESCE(p.branch_code, i.branch_code, (SELECT b.code FROM branches b ORDER BY b.is_main DESC, b.code LIMIT 1)),
       p.payment_mode,
       IF(p.payment_mode = 'CHEQUE', LEFT(p.reference, 30), NULL),
       p.payment_date, p.payment_date, p.payment_date, p.amount, 'CLEARED',
       TRIM(CONCAT('Moved from old payments. ', COALESCE(p.reference, ''), ' ', COALESCE(p.notes, ''))),
       p.created_by, p.created_at
  FROM hospital_payments p
  JOIN hospital_invoices i ON i.id = p.invoice_id
 WHERE NOT EXISTS (SELECT 1 FROM hospital_receipts r WHERE r.receipt_no = p.payment_no);

INSERT INTO hospital_allocations (receipt_id, invoice_id, amount, note, allocated_by, allocated_at)
SELECT r.id, p.invoice_id, p.amount, 'Moved from old payments', p.created_by, p.created_at
  FROM hospital_payments p
  JOIN hospital_receipts r ON r.receipt_no = p.payment_no
 WHERE NOT EXISTS (SELECT 1 FROM hospital_allocations a WHERE a.receipt_id = r.id);

-- Invoices whose old "paid" figure does not match their payments keep that
-- figure: the difference is recorded once as a marked allocation (check these).
INSERT INTO hospital_allocations (receipt_id, invoice_id, amount, note, allocated_by)
SELECT NULL, i.id,
       i.amount_paid - COALESCE((SELECT SUM(p.amount) FROM hospital_payments p WHERE p.invoice_id = i.id), 0),
       'Legacy difference: old paid figure without a payment row', 'MIGRATION'
  FROM hospital_invoices i
 WHERE i.ledger_v = 0
   AND i.amount_paid <> COALESCE((SELECT SUM(p.amount) FROM hospital_payments p WHERE p.invoice_id = i.id), 0)
   AND NOT EXISTS (SELECT 1 FROM hospital_allocations a
                    WHERE a.invoice_id = i.id AND a.note LIKE 'Legacy difference%');

SELECT 'Hospital receipts migration complete' AS result;
