-- ============================================================
--  MedStore Pro — Database Schema
--  MySQL 8.0+
--  Run this once on the central server to initialize the DB.
-- ============================================================

CREATE DATABASE IF NOT EXISTS medstore
    CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

USE medstore;

-- ─────────────────────────────────────────
-- Users  (ADMIN + Salesmen SM-001 style)
-- ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS users (
    id              BIGINT PRIMARY KEY AUTO_INCREMENT,
    user_id         VARCHAR(20)  UNIQUE NOT NULL COMMENT 'ADMIN or SM-001',
    full_name       VARCHAR(150) NOT NULL,
    password_hash   VARCHAR(255) NOT NULL,
    role            ENUM('ADMIN','SALESMAN') NOT NULL,
    branch_code     VARCHAR(10)  NOT NULL,
    counter_number  SMALLINT     DEFAULT 1,
    is_active       BOOLEAN      DEFAULT TRUE,
    last_login      DATETIME,
    created_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

-- ─────────────────────────────────────────
-- Medicine Categories
-- ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS categories (
    id          INT PRIMARY KEY AUTO_INCREMENT,
    name        VARCHAR(100) NOT NULL UNIQUE,
    description TEXT
);

INSERT IGNORE INTO categories (name, description) VALUES
('Tablet','Oral solid dosage forms'),
('Capsule','Capsule dosage forms'),
('Syrup','Liquid oral preparations'),
('Injection','Injectable medicines'),
('Ointment','Topical preparations'),
('Drops','Eye / Ear / Nose drops'),
('Powder','Powders and granules'),
('Device','Medical devices & consumables'),
('Supplement','Vitamins & dietary supplements'),
('Cosmetic','OTC cosmetic products');

-- ─────────────────────────────────────────
-- Medicines / Inventory
-- ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS medicines (
    id                BIGINT       PRIMARY KEY AUTO_INCREMENT,
    barcode           VARCHAR(50)  UNIQUE,
    name              VARCHAR(255) NOT NULL,
    generic_name      VARCHAR(255),
    manufacturer      VARCHAR(255),
    category_id       INT          REFERENCES categories(id),
    unit              VARCHAR(20)  DEFAULT 'PCS',
    purchase_price    DECIMAL(10,2) NOT NULL DEFAULT 0.00,
    sale_price        DECIMAL(10,2) NOT NULL DEFAULT 0.00,
    mrp               DECIMAL(10,2),
    tax_percent       DECIMAL(5,2)  DEFAULT 0.00,
    discount_percent  DECIMAL(5,2)  DEFAULT 0.00,
    stock_quantity    DECIMAL(12,4) DEFAULT 0,
    expired_quantity  DECIMAL(12,4) NOT NULL DEFAULT 0  COMMENT 'Stock in batches past their expiry (not sellable)',
    minimum_stock     DECIMAL(10,2) DEFAULT 10.00,
    expiry_date       DATE,
    batch_number      VARCHAR(50),
    rack_location     VARCHAR(50),
    pack_size         INT           DEFAULT 1       COMMENT 'Tablets/units per strip or pack',
    loose_sale_price  DECIMAL(10,2) DEFAULT 0.00   COMMENT 'Price per single tablet (loose sale)',
    is_loose          BOOLEAN       DEFAULT FALSE   COMMENT 'Can sell individual units',
    is_active         BOOLEAN       DEFAULT TRUE,
    created_at        TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    updated_at        TIMESTAMP     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE INDEX idx_med_barcode ON medicines(barcode);
CREATE INDEX idx_med_name    ON medicines(name);
CREATE INDEX idx_med_expiry  ON medicines(expiry_date);

-- ─────────────────────────────────────────
-- Customers
-- ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS customers (
    id               BIGINT       PRIMARY KEY AUTO_INCREMENT,
    customer_code    VARCHAR(20)  UNIQUE,
    name             VARCHAR(255) NOT NULL,
    phone            VARCHAR(20),
    email            VARCHAR(255),
    address          TEXT,
    credit_limit     DECIMAL(12,2) DEFAULT 0.00,
    current_balance  DECIMAL(12,2) DEFAULT 0.00,
    is_active        BOOLEAN       DEFAULT TRUE,
    created_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    updated_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE INDEX idx_cust_phone ON customers(phone);
CREATE INDEX idx_cust_code  ON customers(customer_code);

-- ─────────────────────────────────────────
-- Bills — HOT STORAGE (current year)
-- Monthly RANGE partitions on bill_year_month (YYYYMM int)
-- ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS bills (
    id               BIGINT        NOT NULL AUTO_INCREMENT,
    invoice_number   VARCHAR(50)   NOT NULL,
    bill_year_month  INT           NOT NULL COMMENT 'YYYYMM for partitioning',
    bill_date        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    customer_id      BIGINT,
    customer_name    VARCHAR(255),
    salesman_id      BIGINT,
    salesman_user_id VARCHAR(20),
    branch_code      VARCHAR(10),
    subtotal         DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    discount_amount  DECIMAL(12,2)          DEFAULT 0.00,
    tax_amount       DECIMAL(12,2)          DEFAULT 0.00,
    total_amount     DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    amount_paid      DECIMAL(12,2)          DEFAULT 0.00,
    change_amount    DECIMAL(12,2)          DEFAULT 0.00,
    payment_method   ENUM('CASH','CARD','CREDIT','UPI','EASYPAISA') DEFAULT 'CASH',
    status           ENUM('COMPLETED','CANCELLED','REFUNDED','EDITED') DEFAULT 'COMPLETED',
    notes            TEXT,
    created_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id, bill_year_month),
    UNIQUE KEY uk_invoice_month (invoice_number, bill_year_month),
    INDEX idx_bill_date (bill_date),
    INDEX idx_bill_customer (customer_id),
    INDEX idx_bill_salesman (salesman_user_id)
)
PARTITION BY RANGE (bill_year_month) (
    PARTITION p_old   VALUES LESS THAN (202501),
    PARTITION p_202501 VALUES LESS THAN (202502),
    PARTITION p_202502 VALUES LESS THAN (202503),
    PARTITION p_202503 VALUES LESS THAN (202504),
    PARTITION p_202504 VALUES LESS THAN (202505),
    PARTITION p_202505 VALUES LESS THAN (202506),
    PARTITION p_202506 VALUES LESS THAN (202507),
    PARTITION p_202507 VALUES LESS THAN (202508),
    PARTITION p_202508 VALUES LESS THAN (202509),
    PARTITION p_202509 VALUES LESS THAN (202510),
    PARTITION p_202510 VALUES LESS THAN (202511),
    PARTITION p_202511 VALUES LESS THAN (202512),
    PARTITION p_202512 VALUES LESS THAN (202513),
    PARTITION p_202601 VALUES LESS THAN (202602),
    PARTITION p_202602 VALUES LESS THAN (202603),
    PARTITION p_202603 VALUES LESS THAN (202604),
    PARTITION p_202604 VALUES LESS THAN (202605),
    PARTITION p_202605 VALUES LESS THAN (202606),
    PARTITION p_202606 VALUES LESS THAN (202607),
    PARTITION p_202607 VALUES LESS THAN (202608),
    PARTITION p_202608 VALUES LESS THAN (202609),
    PARTITION p_202609 VALUES LESS THAN (202610),
    PARTITION p_202610 VALUES LESS THAN (202611),
    PARTITION p_202611 VALUES LESS THAN (202612),
    PARTITION p_202612 VALUES LESS THAN (202613),
    PARTITION p_future VALUES LESS THAN MAXVALUE
);

-- ─────────────────────────────────────────
-- Bill Line Items
-- ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS bill_items (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    bill_id          BIGINT        NOT NULL,
    medicine_id      BIGINT,
    medicine_name    VARCHAR(255)  NOT NULL,
    barcode          VARCHAR(50),
    batch_number     VARCHAR(50),
    quantity         DECIMAL(10,2) NOT NULL,
    unit_price       DECIMAL(10,2) NOT NULL,
    discount_percent DECIMAL(5,2)  DEFAULT 0.00,
    tax_percent      DECIMAL(5,2)  DEFAULT 0.00,
    line_total       DECIMAL(12,2) NOT NULL,
    INDEX idx_bi_bill  (bill_id),
    INDEX idx_bi_med   (medicine_id)
);

-- ─────────────────────────────────────────
-- WARM STORAGE  (1–2 year-old bills, MySQL)
-- ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS bills_warm (
    id               BIGINT        PRIMARY KEY,
    invoice_number   VARCHAR(50)   NOT NULL UNIQUE,
    bill_date        DATETIME      NOT NULL,
    customer_id      BIGINT,
    customer_name    VARCHAR(255),
    salesman_user_id VARCHAR(20),
    branch_code      VARCHAR(10),
    subtotal         DECIMAL(12,2),
    discount_amount  DECIMAL(12,2),
    tax_amount       DECIMAL(12,2),
    total_amount     DECIMAL(12,2),
    payment_method   VARCHAR(20),
    status           VARCHAR(20),
    items_json       MEDIUMTEXT    COMMENT 'JSON-serialised bill items',
    archived_at      TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_warm_date   (bill_date),
    INDEX idx_warm_branch (branch_code)
);

-- ─────────────────────────────────────────
-- COLD-STORAGE ARCHIVE METADATA
-- (actual data lives in Parquet files)
-- ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS archive_metadata (
    id              INT          PRIMARY KEY AUTO_INCREMENT,
    archive_year    INT          NOT NULL,
    archive_month   TINYINT      NOT NULL,
    file_path       VARCHAR(500) NOT NULL,
    record_count    BIGINT       DEFAULT 0,
    file_size_bytes BIGINT       DEFAULT 0,
    compressed      BOOLEAN      DEFAULT TRUE,
    created_at      TIMESTAMP    DEFAULT CURRENT_TIMESTAMP,
    UNIQUE KEY uk_year_month (archive_year, archive_month)
);

-- ─────────────────────────────────────────
-- Cash-Flow Ledger
-- ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS cash_flow (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    entry_date       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    entry_type       ENUM('SALE','PURCHASE','EXPENSE','REFUND',
                          'ADJUSTMENT','OPENING_BALANCE','HOSPITAL_RECEIPT','HOSPITAL_BOUNCE','EDIT_REVERSAL') NOT NULL,
    reference_number VARCHAR(50),
    description      VARCHAR(500),
    credit_amount    DECIMAL(12,2) DEFAULT 0.00,
    debit_amount     DECIMAL(12,2) DEFAULT 0.00,
    running_balance  DECIMAL(14,2) DEFAULT 0.00,
    branch_code      VARCHAR(10),
    user_id          VARCHAR(20),
    created_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_cf_date   (entry_date),
    INDEX idx_cf_branch (branch_code),
    INDEX idx_cf_ref    (reference_number)
);

-- ─────────────────────────────────────────
-- Application Settings
-- ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS app_settings (
    setting_key   VARCHAR(100) PRIMARY KEY,
    setting_value TEXT,
    description   VARCHAR(500),
    updated_at    TIMESTAMP DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

INSERT IGNORE INTO app_settings (setting_key, setting_value, description) VALUES
('store_name',           'MedStore Pro',                    'Store display name'),
('store_address',        '',                                'Full store address'),
('store_phone',          '',                                'Contact number'),
('store_email',          '',                                'Contact email'),
('gstin',                '',                                'GST Identification Number'),
('currency_symbol',      'Rs.',                             'Currency symbol shown on bills'),
('invoice_prefix',       'INV',                             'Invoice number prefix'),
('thermal_printer_name', '',                                'Default thermal printer name'),
('receipt_footer',       'Thank you for your purchase!',    'Footer text on thermal receipt'),
('low_stock_threshold',  '10',                              'Alert when qty falls below this'),
('expiry_alert_days',    '30',                              'Alert N days before expiry'),
('hot_storage_months',   '12',                              'Months in hot MySQL storage'),
('warm_storage_years',   '2',                               'Years in warm MySQL storage'),
('cold_storage_path',    './archive',                       'Folder for cold Parquet archives'),
('redis_host',           'localhost',                       'Redis host'),
('redis_port',           '6379',                           'Redis port'),
('branch_code',          'BR001',                          'Branch code (5 chars)'),
('tax_mode',             'INCLUSIVE',                      'INCLUSIVE or EXCLUSIVE tax');

-- ─────────────────────────────────────────
-- Suppliers (Medicine Companies / Distributors)
-- ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS suppliers (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    supplier_code    VARCHAR(20)   UNIQUE NOT NULL,
    name             VARCHAR(255)  NOT NULL,
    contact_person   VARCHAR(150),
    phone            VARCHAR(20),
    email            VARCHAR(255),
    address          TEXT,
    city             VARCHAR(100),
    credit_days      INT           DEFAULT 30  COMMENT 'Payment due days',
    credit_limit     DECIMAL(12,2) DEFAULT 0.00,
    current_balance  DECIMAL(12,2) DEFAULT 0.00 COMMENT 'Amount we owe supplier (positive = we owe)',
    is_active        BOOLEAN       DEFAULT TRUE,
    notes            TEXT,
    created_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    updated_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    INDEX idx_sup_code (supplier_code),
    INDEX idx_sup_name (name)
);

-- ─────────────────────────────────────────
-- Purchases (Stock In / Purchase Invoices)
-- ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS purchases (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    purchase_number  VARCHAR(50)   UNIQUE NOT NULL,
    purchase_date    DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    supplier_id      BIGINT        REFERENCES suppliers(id),
    supplier_name    VARCHAR(255),
    subtotal         DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    discount_amount  DECIMAL(12,2)          DEFAULT 0.00,
    tax_amount       DECIMAL(12,2)          DEFAULT 0.00,
    total_amount     DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    amount_paid      DECIMAL(12,2)          DEFAULT 0.00,
    payment_method   ENUM('CASH','CREDIT','CHEQUE','BANK') DEFAULT 'CREDIT',
    status           ENUM('RECEIVED','PARTIAL','CANCELLED') DEFAULT 'RECEIVED',
    invoice_ref      VARCHAR(100)  COMMENT 'Supplier invoice number',
    notes            TEXT,
    branch_code      VARCHAR(10),
    created_by       VARCHAR(20),
    created_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_pur_date     (purchase_date),
    INDEX idx_pur_supplier (supplier_id)
);

-- ─────────────────────────────────────────
-- Purchase Items (Line items of each purchase)
-- ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS purchase_items (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    purchase_id      BIGINT        NOT NULL REFERENCES purchases(id),
    medicine_id      BIGINT        NOT NULL REFERENCES medicines(id),
    medicine_name    VARCHAR(255),
    batch_number     VARCHAR(50),
    expiry_date      DATE,
    quantity         DECIMAL(10,2) NOT NULL DEFAULT 0.00,
    bonus_quantity   DECIMAL(10,2)          DEFAULT 0.00 COMMENT 'Free units from supplier',
    purchase_price   DECIMAL(10,2) NOT NULL DEFAULT 0.00,
    discount_percent DECIMAL(5,2)           DEFAULT 0.00,
    tax_percent      DECIMAL(5,2)           DEFAULT 0.00,
    total_amount     DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    INDEX idx_pi_purchase  (purchase_id),
    INDEX idx_pi_medicine  (medicine_id)
);

-- ─────────────────────────────────────────
-- Sale Returns (Customer returns medicine)
-- ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS sale_returns (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    return_number    VARCHAR(50)   UNIQUE NOT NULL,
    return_date      DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    original_invoice VARCHAR(50)   COMMENT 'Original sale invoice number',
    customer_id      BIGINT,
    customer_name    VARCHAR(255),
    total_amount     DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    refund_method    ENUM('CASH','CREDIT','EXCHANGE') DEFAULT 'CASH',
    reason           VARCHAR(500),
    status           ENUM('COMPLETED','CANCELLED') DEFAULT 'COMPLETED',
    branch_code      VARCHAR(10),
    created_by       VARCHAR(20),
    created_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    INDEX idx_ret_date    (return_date),
    INDEX idx_ret_invoice (original_invoice)
);

-- ─────────────────────────────────────────
-- Sale Return Items
-- ─────────────────────────────────────────
CREATE TABLE IF NOT EXISTS sale_return_items (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    return_id        BIGINT        NOT NULL REFERENCES sale_returns(id),
    medicine_id      BIGINT        NOT NULL REFERENCES medicines(id),
    medicine_name    VARCHAR(255),
    quantity         DECIMAL(10,2) NOT NULL DEFAULT 0.00,
    sale_price       DECIMAL(10,2) NOT NULL DEFAULT 0.00,
    total_amount     DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    INDEX idx_sri_return   (return_id),
    INDEX idx_sri_medicine (medicine_id)
);

-- ─────────────────────────────────────────
-- Extend medicines with new fields
-- (Run these ALTER statements if upgrading existing DB)
-- ─────────────────────────────────────────
ALTER TABLE medicines ADD COLUMN supplier_id       BIGINT       DEFAULT NULL;
ALTER TABLE medicines ADD COLUMN is_fridge         BOOLEAN      DEFAULT FALSE;
ALTER TABLE medicines ADD COLUMN carton_size       INT          DEFAULT 0;
ALTER TABLE medicines ADD COLUMN purchase_discount DECIMAL(5,2) DEFAULT 0.00;
ALTER TABLE medicines ADD COLUMN bonus_threshold   INT          DEFAULT 0;
ALTER TABLE medicines ADD COLUMN bonus_qty         INT          DEFAULT 0;
ALTER TABLE suppliers ADD COLUMN company_name      VARCHAR(200) NULL;
ALTER TABLE purchase_items ADD COLUMN sale_price   DECIMAL(10,2) NULL;
ALTER TABLE purchase_items ADD COLUMN mrp          DECIMAL(10,2) NULL;
