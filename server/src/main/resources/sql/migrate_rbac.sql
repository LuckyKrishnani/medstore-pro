-- ============================================================
--  Branch-based role access: 4 roles, per-branch Udhar / hospital
--  customers, order requirements sent to the main branch.
--  Safe to run repeatedly (SchemaInitializer skips "already exists" /
--  "duplicate" errors). Rows still without a branch afterwards are given
--  the main branch by BranchBootstrap.
-- ============================================================

-- ── Roles ───────────────────────────────────────────────────
ALTER TABLE users MODIFY role VARCHAR(20) NOT NULL;
UPDATE users SET role = 'BRANCH_HEAD' WHERE role = 'ADMIN';

-- One Branch Head per branch: if a branch had several ADMINs, the earliest
-- account stays Branch Head and the others become Administrators.
UPDATE users u
  JOIN (SELECT branch_code, MIN(id) AS keep_id FROM users
         WHERE role = 'BRANCH_HEAD' GROUP BY branch_code) k
    ON u.branch_code = k.branch_code
   SET u.role = 'ADMINISTRATOR'
 WHERE u.role = 'BRANCH_HEAD' AND u.id <> k.keep_id;

ALTER TABLE users ADD COLUMN head_of VARCHAR(10)
  GENERATED ALWAYS AS (IF(role = 'BRANCH_HEAD', branch_code, NULL)) STORED;
ALTER TABLE users ADD UNIQUE INDEX uq_one_head (head_of);

-- ── Udhar and hospital customers belong to a branch ─────────
ALTER TABLE customers          ADD COLUMN branch_code VARCHAR(10) NULL;
ALTER TABLE customers          ADD INDEX idx_cust_branch (branch_code);
ALTER TABLE hospital_customers ADD COLUMN branch_code VARCHAR(10) NULL;
ALTER TABLE hospital_customers ADD INDEX idx_hcust_branch (branch_code);

-- Assign each existing customer to the branch where they have most bills
-- (hospital customers: most invoices). The rest get the main branch.
UPDATE customers c
   SET c.branch_code = (SELECT b.branch_code FROM bills b
                         WHERE b.customer_id = c.id AND b.branch_code IS NOT NULL
                         GROUP BY b.branch_code ORDER BY COUNT(*) DESC, b.branch_code LIMIT 1)
 WHERE c.branch_code IS NULL;
UPDATE hospital_customers h
   SET h.branch_code = (SELECT i.branch_code FROM hospital_invoices i
                         WHERE i.customer_id = h.id AND i.branch_code IS NOT NULL
                         GROUP BY i.branch_code ORDER BY COUNT(*) DESC, i.branch_code LIMIT 1)
 WHERE h.branch_code IS NULL;

-- ── Purchase orders: registered at main, for a branch ───────
ALTER TABLE purchase_orders ADD COLUMN for_branch VARCHAR(10) NULL;
UPDATE purchase_orders SET for_branch = branch_code WHERE for_branch IS NULL;
ALTER TABLE purchase_orders ADD INDEX idx_po_for_branch (for_branch);

-- ── Order requirements: what a branch needs, sent to main ───
CREATE TABLE IF NOT EXISTS order_requirements (
    id                BIGINT        PRIMARY KEY AUTO_INCREMENT,
    branch_code       VARCHAR(10)   NOT NULL,
    medicine_id       BIGINT        NOT NULL,
    medicine_name     VARCHAR(255)  NOT NULL,
    manufacturer      VARCHAR(255)  NULL,
    quantity          DECIMAL(12,2) NOT NULL,
    current_stock     DECIMAL(12,4) NULL,
    status            VARCHAR(15)   NOT NULL DEFAULT 'REQUESTED',
    notes             VARCHAR(500)  NULL,
    created_by        VARCHAR(20)   NULL,
    created_at        TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    purchase_order_id BIGINT        NULL,
    updated_at        TIMESTAMP     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_req_branch_status (branch_code, status),
    INDEX idx_req_po (purchase_order_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
