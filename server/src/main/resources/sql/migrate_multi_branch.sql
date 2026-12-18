-- ============================================================
--  Multi-branch migration (cloud version)
--  Safe to run repeatedly: "already exists" / "duplicate" errors are ignored
--  by SchemaInitializer. Existing rows are assigned to the main branch by
--  BranchBootstrap (Java), because the main branch code is configurable.
-- ============================================================

-- Branch registry
CREATE TABLE IF NOT EXISTS branches (
    code        VARCHAR(10)  NOT NULL PRIMARY KEY,
    name        VARCHAR(150) NOT NULL,
    address     VARCHAR(255),
    phone       VARCHAR(30),
    gstin       VARCHAR(20),
    is_main     TINYINT(1)   NOT NULL DEFAULT 0,
    is_active   TINYINT(1)   NOT NULL DEFAULT 1,
    created_at  TIMESTAMP    DEFAULT CURRENT_TIMESTAMP
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Stock is per branch: each branch has its own medicine/batch rows
ALTER TABLE medicines ADD COLUMN branch_code VARCHAR(10) NULL AFTER id;
ALTER TABLE medicines ADD INDEX idx_med_branch (branch_code);
ALTER TABLE medicines DROP INDEX barcode;
ALTER TABLE medicines ADD UNIQUE KEY uq_med_branch_barcode (branch_code, barcode);

-- Counters are numbered per branch (Counter 1 exists in every branch)
ALTER TABLE counter_status ADD COLUMN branch_code VARCHAR(10) NOT NULL DEFAULT '' FIRST;
ALTER TABLE counter_status DROP PRIMARY KEY, ADD PRIMARY KEY (branch_code, counter_number);

-- Udhar (credit) repayments are recorded at a branch
ALTER TABLE udhar_payments ADD COLUMN branch_code VARCHAR(10) NULL;
ALTER TABLE udhar_payments ADD INDEX idx_udhar_branch (branch_code);

-- Hospital payments are recorded at a branch
ALTER TABLE hospital_payments ADD COLUMN branch_code VARCHAR(10) NULL;

-- Faster branch-filtered reads on the busiest tables
ALTER TABLE bills ADD INDEX idx_bills_branch_date (branch_code, bill_date);
ALTER TABLE purchases ADD INDEX idx_purchases_branch (branch_code);
ALTER TABLE sale_returns ADD INDEX idx_sr_branch (branch_code);
ALTER TABLE supplier_returns ADD INDEX idx_supr_branch (branch_code);
ALTER TABLE purchase_orders ADD INDEX idx_po_branch (branch_code);
ALTER TABLE hospital_invoices ADD INDEX idx_hi_branch (branch_code);
ALTER TABLE counter_closings ADD INDEX idx_cc_branch (branch_code);
