-- ============================================================
--  Return policy (design of 17-Dec-2026): only with the bill, within
--  return.days of the bill date, uncut and undamaged strips/packs.
--  Safe to run repeatedly.
-- ============================================================

-- Old returns made without a bill keep a visible marker; new ones always carry the bill
UPDATE sale_returns SET original_invoice = '(none)' WHERE original_invoice IS NULL OR original_invoice = '';
ALTER TABLE sale_returns MODIFY original_invoice VARCHAR(50) NOT NULL;
ALTER TABLE sale_returns ADD COLUMN bill_id   BIGINT   NULL;
ALTER TABLE sale_returns ADD COLUMN bill_date DATETIME NULL;

ALTER TABLE sale_return_items ADD COLUMN bill_item_id    BIGINT       NULL;
ALTER TABLE sale_return_items ADD COLUMN sale_unit       ENUM('STRIP','PACK') NOT NULL DEFAULT 'PACK';
ALTER TABLE sale_return_items ADD COLUMN condition_ok    TINYINT(1)   NOT NULL DEFAULT 0;
ALTER TABLE sale_return_items ADD COLUMN condition_notes VARCHAR(200) NULL;
ALTER TABLE sale_return_items ADD INDEX idx_sri_bill_item (bill_item_id);

INSERT IGNORE INTO app_settings (setting_key, setting_value, description)
  VALUES ('return.days', '7', 'Days after the bill date that a return is accepted');
