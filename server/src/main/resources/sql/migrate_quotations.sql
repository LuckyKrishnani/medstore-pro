-- ============================================================
--  Quick quotations ("MedStore Pro — quotation and tender module",
--  18-Dec-2026, section "Quotation format"). Safe to run repeatedly.
--
--  Numbers QT-<branch>-<year>-NNNN come from quotation_counters,
--  one row per branch per year, so a new year starts again at 0001
--  and a deleted quotation's number is never given out again.
-- ============================================================

CREATE TABLE IF NOT EXISTS quotations (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    quotation_no    VARCHAR(30)  NOT NULL UNIQUE,
    branch_code     VARCHAR(10)  NOT NULL,
    quotation_date  DATE         NOT NULL,
    valid_days      INT          NOT NULL DEFAULT 15,
    customer_name   VARCHAR(150) NULL,
    reference       VARCHAR(100) NULL,
    created_by      VARCHAR(20)  NULL,
    created_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_quotations_branch_date (branch_code, quotation_date)
);

CREATE TABLE IF NOT EXISTS quotation_items (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    quotation_id    BIGINT        NOT NULL,
    line_no         INT           NOT NULL,
    medicine_name   VARCHAR(200)  NOT NULL,
    price           DECIMAL(12,2) NOT NULL,
    INDEX idx_quotation_items_q (quotation_id),
    CONSTRAINT fk_quotation_items_q FOREIGN KEY (quotation_id) REFERENCES quotations(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS quotation_counters (
    branch_code VARCHAR(10) NOT NULL,
    year        INT         NOT NULL,
    last_no     INT         NOT NULL DEFAULT 0,
    PRIMARY KEY (branch_code, year)
);

-- Pak size per line (added 18-Dec-2026); "Duplicate column" is ignored on later runs.
ALTER TABLE quotation_items ADD COLUMN pak_size VARCHAR(40) NULL AFTER medicine_name;
