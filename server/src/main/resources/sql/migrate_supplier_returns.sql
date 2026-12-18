-- Migration: Supplier Return tables
-- Run with: mysql -u root -p123 medstore < migrate_supplier_returns.sql

CREATE TABLE IF NOT EXISTS supplier_returns (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    return_number    VARCHAR(50)   UNIQUE NOT NULL,
    return_date      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    supplier_id      BIGINT,
    supplier_name    VARCHAR(255),
    purchase_ref     VARCHAR(100),
    total_amount     DECIMAL(12,2) DEFAULT 0.00,
    refund_method    ENUM('CASH','CREDIT','ADJUSTMENT') DEFAULT 'CREDIT',
    reason           VARCHAR(500),
    status           ENUM('COMPLETED','CANCELLED') DEFAULT 'COMPLETED',
    branch_code      VARCHAR(10),
    created_by       VARCHAR(20),
    created_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS supplier_return_items (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    return_id        BIGINT        NOT NULL,
    medicine_id      BIGINT        NOT NULL,
    medicine_name    VARCHAR(255),
    batch_number     VARCHAR(50),
    quantity         DECIMAL(10,2) DEFAULT 0.00,
    purchase_price   DECIMAL(10,2) DEFAULT 0.00,
    total_amount     DECIMAL(12,2) DEFAULT 0.00
);

SELECT 'Supplier return tables created' AS result;
