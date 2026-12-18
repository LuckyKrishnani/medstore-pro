-- Smart Purchase Order system migration

CREATE TABLE IF NOT EXISTS medicine_suppliers (
    id                BIGINT        PRIMARY KEY AUTO_INCREMENT,
    medicine_id       BIGINT        NOT NULL,
    supplier_id       BIGINT        NOT NULL,
    purchase_price    DECIMAL(10,2) NOT NULL DEFAULT 0.00,
    purchase_discount DECIMAL(5,2)  DEFAULT 0.00,
    is_preferred      TINYINT(1)    DEFAULT 0,
    notes             TEXT,
    created_at        TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    updated_at        TIMESTAMP     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE KEY uq_med_sup (medicine_id, supplier_id),
    CONSTRAINT fk_ms_medicine FOREIGN KEY (medicine_id) REFERENCES medicines(id),
    CONSTRAINT fk_ms_supplier FOREIGN KEY (supplier_id) REFERENCES suppliers(id)
);

CREATE TABLE IF NOT EXISTS purchase_orders (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    order_number     VARCHAR(50)   UNIQUE NOT NULL,
    order_date       DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP,
    supplier_id      BIGINT        NOT NULL,
    supplier_name    VARCHAR(255),
    status           ENUM('DRAFT','SENT','RECEIVED','CANCELLED') DEFAULT 'DRAFT',
    total_amount     DECIMAL(12,2) DEFAULT 0.00,
    notes            TEXT,
    branch_code      VARCHAR(10),
    created_by       VARCHAR(20),
    created_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP,
    updated_at       TIMESTAMP     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_po_supplier FOREIGN KEY (supplier_id) REFERENCES suppliers(id)
);

CREATE TABLE IF NOT EXISTS purchase_order_items (
    id               BIGINT        PRIMARY KEY AUTO_INCREMENT,
    order_id         BIGINT        NOT NULL,
    medicine_id      BIGINT        NOT NULL,
    medicine_name    VARCHAR(255),
    current_stock    DECIMAL(10,2) DEFAULT 0.00,
    minimum_stock    DECIMAL(10,2) DEFAULT 0.00,
    order_qty        DECIMAL(10,2) DEFAULT 0.00,
    purchase_price   DECIMAL(10,2) DEFAULT 0.00,
    total_amount     DECIMAL(12,2) DEFAULT 0.00,
    CONSTRAINT fk_poi_order    FOREIGN KEY (order_id)    REFERENCES purchase_orders(id) ON DELETE CASCADE,
    CONSTRAINT fk_poi_medicine FOREIGN KEY (medicine_id) REFERENCES medicines(id)
);

-- Seed medicine_suppliers from existing medicines.supplier_id (one-time, IGNORE duplicates)
INSERT IGNORE INTO medicine_suppliers (medicine_id, supplier_id, purchase_price, purchase_discount, is_preferred)
SELECT m.id,
       m.supplier_id,
       COALESCE(m.purchase_price, 0.00),
       COALESCE(m.purchase_discount, 0.00),
       1
FROM medicines m
WHERE m.supplier_id IS NOT NULL
  AND m.supplier_id > 0
  AND m.is_active = 1;

SELECT 'Smart order migration complete' AS result;
