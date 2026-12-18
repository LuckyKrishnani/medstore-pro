-- ============================================================
--  Phase 2: batch-wise stock (FEFO), stock ledger, audit log,
--  manager approval PIN, branch stock transfers, controlled drugs.
--  Safe to run repeatedly: "already exists" / "duplicate" errors are
--  ignored by SchemaInitializer. Opening batches for existing stock are
--  created by StockBootstrap (Java) after branch codes are assigned.
-- ============================================================

-- ── Batches: one medicine (per branch) has many batches ─────
CREATE TABLE IF NOT EXISTS medicine_batches (
    id              BIGINT        PRIMARY KEY AUTO_INCREMENT,
    medicine_id     BIGINT        NOT NULL,
    branch_code     VARCHAR(10)   NOT NULL,
    batch_number    VARCHAR(50)   NOT NULL DEFAULT '',
    expiry_date     DATE          NULL,
    quantity        DECIMAL(12,4) NOT NULL DEFAULT 0,
    purchase_price  DECIMAL(10,2) NULL,
    mrp             DECIMAL(10,2) NULL,
    source          VARCHAR(20)   NOT NULL DEFAULT 'PURCHASE',
    received_at     TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_batch_med_exp (medicine_id, expiry_date),
    INDEX idx_batch_branch_exp (branch_code, expiry_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ── Stock ledger: every change to every batch ───────────────
CREATE TABLE IF NOT EXISTS stock_movements (
    id              BIGINT        PRIMARY KEY AUTO_INCREMENT,
    branch_code     VARCHAR(10)   NOT NULL,
    medicine_id     BIGINT        NOT NULL,
    batch_id        BIGINT        NULL,
    qty_change      DECIMAL(12,4) NOT NULL,
    movement_type   VARCHAR(30)   NOT NULL,
    ref_no          VARCHAR(60)   NULL,
    user_id         VARCHAR(50)   NULL,
    created_at      TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_mov_ref (movement_type, ref_no),
    INDEX idx_mov_med (medicine_id, created_at),
    INDEX idx_mov_branch_date (branch_code, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ── Audit log: who did what, when, before and after ─────────
CREATE TABLE IF NOT EXISTS audit_log (
    id              BIGINT        PRIMARY KEY AUTO_INCREMENT,
    created_at      TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    branch_code     VARCHAR(10)   NULL,
    user_id         VARCHAR(50)   NULL,
    action          VARCHAR(40)   NOT NULL,
    entity          VARCHAR(40)   NULL,
    entity_ref      VARCHAR(100)  NULL,
    old_value       TEXT          NULL,
    new_value       TEXT          NULL,
    approved_by     VARCHAR(50)   NULL,
    details         VARCHAR(500)  NULL,
    INDEX idx_audit_branch_date (branch_code, created_at),
    INDEX idx_audit_action (action, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ── Manager approval PIN (admins only) ──────────────────────
ALTER TABLE users ADD COLUMN approval_pin_hash VARCHAR(100) NULL;

-- ── Controlled drugs ────────────────────────────────────────
ALTER TABLE medicines ADD COLUMN is_controlled TINYINT(1) NOT NULL DEFAULT 0;

CREATE TABLE IF NOT EXISTS controlled_drug_register (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    branch_code      VARCHAR(10)   NOT NULL,
    entry_date       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    invoice_number   VARCHAR(30)   NOT NULL,
    medicine_id      BIGINT        NOT NULL,
    medicine_name    VARCHAR(255)  NOT NULL,
    batch_number     VARCHAR(120)  NULL,
    quantity         DECIMAL(12,4) NOT NULL,
    patient_name     VARCHAR(150)  NOT NULL,
    patient_phone    VARCHAR(30)   NULL,
    patient_cnic     VARCHAR(20)   NULL,
    patient_address  VARCHAR(255)  NULL,
    prescriber_name  VARCHAR(150)  NOT NULL,
    prescription_ref VARCHAR(100)  NULL,
    user_id          VARCHAR(50)   NULL,
    status           VARCHAR(15)   NOT NULL DEFAULT 'SOLD',
    INDEX idx_cdr_branch_date (branch_code, entry_date),
    INDEX idx_cdr_invoice (invoice_number)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- ── Stock transfers between branches ────────────────────────
CREATE TABLE IF NOT EXISTS stock_transfers (
    id              BIGINT        PRIMARY KEY AUTO_INCREMENT,
    transfer_no     VARCHAR(30)   NOT NULL UNIQUE,
    from_branch     VARCHAR(10)   NOT NULL,
    to_branch       VARCHAR(10)   NOT NULL,
    status          VARCHAR(15)   NOT NULL DEFAULT 'DISPATCHED',
    notes           VARCHAR(255)  NULL,
    created_by      VARCHAR(50)   NULL,
    created_at      TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    received_by     VARCHAR(50)   NULL,
    received_at     TIMESTAMP     NULL,
    INDEX idx_tr_from (from_branch, created_at),
    INDEX idx_tr_to (to_branch, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS stock_transfer_items (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    transfer_id      BIGINT        NOT NULL,
    from_medicine_id BIGINT        NOT NULL,
    from_batch_id    BIGINT        NULL,
    to_medicine_id   BIGINT        NULL,
    medicine_name    VARCHAR(255)  NOT NULL,
    barcode          VARCHAR(50)   NULL,
    batch_number     VARCHAR(50)   NULL,
    expiry_date      DATE          NULL,
    quantity         DECIMAL(12,4) NOT NULL,
    purchase_price   DECIMAL(10,2) NULL,
    mrp              DECIMAL(10,2) NULL,
    INDEX idx_tri_transfer (transfer_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Medicines registered from the built-in catalogue: 1 until stock first arrives
-- (keeps never-stocked catalogue items out of low-stock lists and reorder suggestions).
ALTER TABLE medicines ADD COLUMN from_catalog TINYINT(1) NOT NULL DEFAULT 0;
