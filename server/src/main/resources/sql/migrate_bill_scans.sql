-- ============================================================
--  Automatic purchase entry from distributor bill photos
--  (design of 17-Dec-2026). Safe to run repeatedly.
--
--  A scanned bill is a draft in bill_scans until someone presses
--  Save purchase; only then is a row written to purchases (with
--  scan_id pointing back here). Drafts never appear in purchase
--  lists, analytics or balances.
-- ============================================================

CREATE TABLE IF NOT EXISTS bill_scans (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    branch_code  VARCHAR(10)  NOT NULL,
    uploaded_by  VARCHAR(20)  NULL,
    uploaded_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    pages        INT          NOT NULL DEFAULT 0,
    image_path   VARCHAR(255) NULL,
    raw_result   MEDIUMTEXT   NULL,
    draft        MEDIUMTEXT   NULL,
    status       VARCHAR(15)  NOT NULL DEFAULT 'DRAFT',
    supplier_id  BIGINT       NULL,
    invoice_ref  VARCHAR(100) NULL,
    purchase_id  BIGINT       NULL,
    reader       VARCHAR(60)  NULL,
    updated_at   TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_bill_scans_branch_status (branch_code, status)
);

-- What each distributor prints for a medicine, learned from the person's choices.
-- Medicines belong to a branch, so the alias does too.
CREATE TABLE IF NOT EXISTS supplier_item_alias (
    branch_code  VARCHAR(10)  NOT NULL,
    supplier_id  BIGINT       NOT NULL,
    name_on_bill VARCHAR(255) NOT NULL,
    medicine_id  BIGINT       NOT NULL,
    times_used   INT          NOT NULL DEFAULT 1,
    last_used    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (branch_code, supplier_id, name_on_bill)
);

ALTER TABLE purchases ADD COLUMN scan_id BIGINT NULL;
ALTER TABLE suppliers ADD COLUMN ntn VARCHAR(30) NULL;

-- One purchase per distributor invoice. Blank references become NULL first (NULLs never collide).
-- If older data already holds a duplicate, the index is skipped (logged at startup) and the
-- duplicate check in PurchaseDAO.save still refuses new ones.
UPDATE purchases SET invoice_ref = NULL WHERE invoice_ref IS NOT NULL AND TRIM(invoice_ref) = '';
UPDATE purchases SET invoice_ref = TRIM(invoice_ref) WHERE invoice_ref IS NOT NULL AND invoice_ref <> TRIM(invoice_ref);
ALTER TABLE purchases ADD UNIQUE INDEX uq_supplier_invoice (supplier_id, invoice_ref);
