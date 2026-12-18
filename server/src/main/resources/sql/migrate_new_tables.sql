-- Migration: Add new tables for Darshan Medical Store

CREATE TABLE IF NOT EXISTS suppliers (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    supplier_code    VARCHAR(20)   UNIQUE NOT NULL,
    name             VARCHAR(255)  NOT NULL,
    contact_person   VARCHAR(150),
    phone            VARCHAR(20),
    email            VARCHAR(255),
    address          TEXT,
    city             VARCHAR(100),
    credit_days      INT           DEFAULT 30,
    credit_limit     DECIMAL(12,2) DEFAULT 0.00,
    current_balance  DECIMAL(12,2) DEFAULT 0.00,
    is_active        BOOLEAN       DEFAULT TRUE,
    notes            TEXT,
    created_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    updated_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS purchases (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    purchase_number  VARCHAR(50)   UNIQUE NOT NULL,
    purchase_date    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    supplier_id      BIGINT,
    supplier_name    VARCHAR(255),
    subtotal         DECIMAL(12,2) DEFAULT 0.00,
    discount_amount  DECIMAL(12,2) DEFAULT 0.00,
    tax_amount       DECIMAL(12,2) DEFAULT 0.00,
    total_amount     DECIMAL(12,2) DEFAULT 0.00,
    amount_paid      DECIMAL(12,2) DEFAULT 0.00,
    payment_method   ENUM('CASH','CREDIT','CHEQUE','BANK') DEFAULT 'CREDIT',
    status           ENUM('RECEIVED','PARTIAL','CANCELLED') DEFAULT 'RECEIVED',
    invoice_ref      VARCHAR(100),
    notes            TEXT,
    branch_code      VARCHAR(10),
    created_by       VARCHAR(20),
    created_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS purchase_items (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    purchase_id      BIGINT        NOT NULL,
    medicine_id      BIGINT        NOT NULL,
    medicine_name    VARCHAR(255),
    batch_number     VARCHAR(50),
    expiry_date      DATE,
    quantity         DECIMAL(10,2) DEFAULT 0.00,
    bonus_quantity   DECIMAL(10,2) DEFAULT 0.00,
    purchase_price   DECIMAL(10,2) DEFAULT 0.00,
    discount_percent DECIMAL(5,2)  DEFAULT 0.00,
    tax_percent      DECIMAL(5,2)  DEFAULT 0.00,
    total_amount     DECIMAL(12,2) DEFAULT 0.00
);

CREATE TABLE IF NOT EXISTS sale_returns (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    return_number    VARCHAR(50)   UNIQUE NOT NULL,
    return_date      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    original_invoice VARCHAR(50),
    customer_id      BIGINT,
    customer_name    VARCHAR(255),
    total_amount     DECIMAL(12,2) DEFAULT 0.00,
    refund_method    ENUM('CASH','CREDIT','EXCHANGE') DEFAULT 'CASH',
    reason           VARCHAR(500),
    status           ENUM('COMPLETED','CANCELLED') DEFAULT 'COMPLETED',
    branch_code      VARCHAR(10),
    created_by       VARCHAR(20),
    created_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS sale_return_items (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    return_id        BIGINT        NOT NULL,
    medicine_id      BIGINT        NOT NULL,
    medicine_name    VARCHAR(255),
    quantity         DECIMAL(10,2) DEFAULT 0.00,
    sale_price       DECIMAL(10,2) DEFAULT 0.00,
    total_amount     DECIMAL(12,2) DEFAULT 0.00
);

-- Add new columns to medicines (ignore error if column already exists)
ALTER TABLE medicines ADD COLUMN supplier_id       BIGINT       DEFAULT NULL;
ALTER TABLE medicines ADD COLUMN is_fridge         TINYINT(1)   DEFAULT 0;
ALTER TABLE medicines ADD COLUMN carton_size       INT          DEFAULT 0;
ALTER TABLE medicines ADD COLUMN purchase_discount DECIMAL(5,2) DEFAULT 0.00;
ALTER TABLE medicines ADD COLUMN bonus_threshold   INT          DEFAULT 0;
ALTER TABLE medicines ADD COLUMN bonus_qty         INT          DEFAULT 0;

SELECT 'Migration complete' AS result;
