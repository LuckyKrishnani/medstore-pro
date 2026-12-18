-- Hospital Supply / B2B Invoice System

CREATE TABLE IF NOT EXISTS hospital_customers (
    id              BIGINT        PRIMARY KEY AUTO_INCREMENT,
    name            VARCHAR(255)  NOT NULL,
    contact_person  VARCHAR(100),
    address         TEXT,
    city            VARCHAR(100),
    phone           VARCHAR(20),
    email           VARCHAR(100),
    ntn             VARCHAR(30),
    credit_days     INT           DEFAULT 30,
    credit_limit    DECIMAL(12,2) DEFAULT 0,
    current_balance DECIMAL(12,2) DEFAULT 0,
    is_active       TINYINT(1)    DEFAULT 1,
    notes           TEXT,
    created_at      TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    updated_at      TIMESTAMP     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS hospital_invoices (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    invoice_number   VARCHAR(50)   UNIQUE NOT NULL,
    invoice_date     DATE          NOT NULL,
    ref_number       VARCHAR(50),
    customer_id      BIGINT        NOT NULL,
    customer_name    VARCHAR(255),
    customer_address TEXT,
    sub_total        DECIMAL(12,2) DEFAULT 0,
    discount_rate    DECIMAL(5,2)  DEFAULT 0,
    discount_amount  DECIMAL(12,2) DEFAULT 0,
    tax_rate         DECIMAL(5,2)  DEFAULT 0,
    tax_amount       DECIMAL(12,2) DEFAULT 0,
    total_amount     DECIMAL(12,2) DEFAULT 0,
    amount_paid      DECIMAL(12,2) DEFAULT 0,
    status           ENUM('DRAFT','ISSUED','PARTIAL','PAID','CANCELLED') DEFAULT 'ISSUED',
    notes            TEXT,
    branch_code      VARCHAR(10),
    created_by       VARCHAR(20),
    created_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    updated_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_hi_customer FOREIGN KEY (customer_id) REFERENCES hospital_customers(id)
);

CREATE TABLE IF NOT EXISTS hospital_invoice_items (
    id          BIGINT        PRIMARY KEY AUTO_INCREMENT,
    invoice_id  BIGINT        NOT NULL,
    medicine_id BIGINT,
    description VARCHAR(255)  NOT NULL,
    pak_size    VARCHAR(50),
    mfg_comp    VARCHAR(100),
    batch_no    VARCHAR(50),
    mfg_date    VARCHAR(20),
    exp_date    VARCHAR(20),
    qty         DECIMAL(10,2) DEFAULT 0,
    rate        DECIMAL(10,2) DEFAULT 0,
    amount      DECIMAL(12,2) DEFAULT 0,
    sort_order  INT           DEFAULT 0,
    CONSTRAINT fk_hii_invoice FOREIGN KEY (invoice_id) REFERENCES hospital_invoices(id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS hospital_payments (
    id           BIGINT        PRIMARY KEY AUTO_INCREMENT,
    payment_no   VARCHAR(50)   UNIQUE NOT NULL,
    invoice_id   BIGINT        NOT NULL,
    customer_id  BIGINT        NOT NULL,
    payment_date DATE          NOT NULL,
    amount       DECIMAL(12,2) NOT NULL,
    payment_mode ENUM('CASH','CHEQUE','BANK_TRANSFER','OTHER') DEFAULT 'CASH',
    reference    VARCHAR(100),
    notes        TEXT,
    created_by   VARCHAR(20),
    created_at   TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_hp_invoice  FOREIGN KEY (invoice_id)  REFERENCES hospital_invoices(id),
    CONSTRAINT fk_hp_customer FOREIGN KEY (customer_id) REFERENCES hospital_customers(id)
);

SELECT 'Hospital supply migration complete' AS result;
