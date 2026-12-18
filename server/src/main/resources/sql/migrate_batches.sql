-- ============================================================
--  Batch & expiry fixes (design of 16-Dec-2026).
--  Safe to run repeatedly: "duplicate"/"already exists" errors are ignored.
-- ============================================================

-- Each batch keeps its own selling price, supplier and purchase reference
ALTER TABLE medicine_batches ADD COLUMN sale_price       DECIMAL(10,2) NULL;
ALTER TABLE medicine_batches ADD COLUMN loose_sale_price DECIMAL(10,2) NULL;
ALTER TABLE medicine_batches ADD COLUMN supplier_id      BIGINT        NULL;
ALTER TABLE medicine_batches ADD COLUMN purchase_ref     VARCHAR(50)   NULL;
ALTER TABLE medicine_batches ADD INDEX idx_batch_med_no (medicine_id, batch_number);

-- Old batches take the medicine's current prices (only where still empty)
UPDATE medicine_batches b JOIN medicines m ON m.id = b.medicine_id
   SET b.sale_price = m.sale_price
 WHERE b.sale_price IS NULL;
UPDATE medicine_batches b JOIN medicines m ON m.id = b.medicine_id
   SET b.loose_sale_price = m.loose_sale_price
 WHERE b.loose_sale_price IS NULL AND m.loose_sale_price IS NOT NULL;

-- stock_quantity = usable stock only; expired stock is kept apart
ALTER TABLE medicines ADD COLUMN expired_quantity DECIMAL(12,4) NOT NULL DEFAULT 0;

-- Which batches each bill line came from
CREATE TABLE IF NOT EXISTS bill_item_batches (
    id            BIGINT        PRIMARY KEY AUTO_INCREMENT,
    bill_item_id  BIGINT        NOT NULL,
    batch_id      BIGINT        NULL,
    batch_number  VARCHAR(50)   NULL,
    expiry_date   DATE          NULL,
    quantity      DECIMAL(12,4) NOT NULL,
    unit_price    DECIMAL(10,2) NULL,
    INDEX idx_bib_item (bill_item_id),
    INDEX idx_bib_batch (batch_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

ALTER TABLE hospital_invoice_items ADD COLUMN batch_id BIGINT NULL;
ALTER TABLE sale_return_items      ADD COLUMN batch_id BIGINT NULL;
ALTER TABLE supplier_return_items  ADD COLUMN batch_id BIGINT NULL;

-- Hospitals can demand a minimum shelf life (days) on what they receive
ALTER TABLE hospital_customers ADD COLUMN min_expiry_days INT NOT NULL DEFAULT 0;

-- Same batch typed differently ('b 12 ', 'B12') is one batch
UPDATE medicine_batches SET batch_number = UPPER(REPLACE(TRIM(batch_number), ' ', ''))
 WHERE batch_number <> UPPER(REPLACE(TRIM(batch_number), ' ', '')) COLLATE utf8mb4_bin;

-- Stock is kept to 4 decimals in batches (loose tablets); the medicine total must not round it
ALTER TABLE medicines MODIFY COLUMN stock_quantity DECIMAL(12,4) DEFAULT 0;
