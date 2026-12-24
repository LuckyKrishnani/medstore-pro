-- ============================================================
--  Medicine lists: index and companies table (24-Dec-2026).
--  Safe to run repeatedly: "duplicate" errors are ignored.
-- ============================================================
ALTER TABLE medicines ADD INDEX idx_med_list (branch_code, is_active, name);

-- Companies (made here so that it exists before anything uses it)
CREATE TABLE IF NOT EXISTS companies (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    name        VARCHAR(200) NOT NULL UNIQUE,
    description VARCHAR(500),
    created_at  TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);
