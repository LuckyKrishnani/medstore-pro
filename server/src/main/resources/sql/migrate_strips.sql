-- ============================================================
--  Sell by strip or full pack only (design of 17-Dec-2026).
--  Safe to run repeatedly: "duplicate"/"already exists" errors are ignored.
--
--  Stock stays stored in packs. A medicine sold by strip counts a strip as
--  1 / strips_per_pack of a pack, so 2.3 packs of a 10-strip box = 23 strips.
--  Nothing is converted: a batch that is not a whole number of strips (left over
--  from old loose-tablet sales) appears on the recount list in Inventory.
-- ============================================================

ALTER TABLE medicines ADD COLUMN strips_per_pack INT        NOT NULL DEFAULT 1;
ALTER TABLE medicines ADD COLUMN sell_by_strip   TINYINT(1) NOT NULL DEFAULT 0;
ALTER TABLE medicines ADD COLUMN units_per_strip INT        NULL;

-- A strip price set at purchase (null = pack price / strips per pack, rounded to the rupee)
ALTER TABLE medicine_batches ADD COLUMN strip_price DECIMAL(10,2) NULL;

-- What each bill line counts
ALTER TABLE bill_items ADD COLUMN sale_unit ENUM('STRIP','PACK') NOT NULL DEFAULT 'PACK';

-- Hospital invoices and transfers use the same two units
ALTER TABLE hospital_invoice_items ADD COLUMN sale_unit ENUM('STRIP','PACK') NOT NULL DEFAULT 'PACK';
ALTER TABLE stock_transfer_items   ADD COLUMN sale_unit ENUM('STRIP','PACK') NOT NULL DEFAULT 'PACK';
ALTER TABLE stock_transfer_items   ADD COLUMN units     DECIMAL(12,4) NULL;
