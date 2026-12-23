package com.medstore.controller;

import com.medstore.model.BatchRules;
import com.medstore.model.BillDraft;
import com.medstore.model.BillDraft.Field;
import com.medstore.model.PurchaseItem;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * A scanned bill's lines as lines of the Purchase screen, and back. Nothing the bill printed is lost on
 * the way: rupee amounts stay rupee amounts, and the line keeps its printed name for the next scan.
 */
final class ScannedLines {

    private static final List<String> ALL_FIELDS = List.of(Field.NAME, Field.MEDICINE, Field.BATCH, Field.EXPIRY, Field.QTY,
            Field.BONUS, Field.TRADE_PRICE, Field.MRP, Field.GROSS, Field.DISCOUNT, Field.TAX, Field.NET, Field.SALE_PRICE, Field.LINE);

    private ScannedLines() {}

    static PurchaseItem item(BillDraft.Line l) {
        PurchaseItem p = new PurchaseItem();
        p.setMedicineId(l.medicineId);
        boolean settled = l.medicineId > 0 || l.isConfirmed(Field.NEW_MEDICINE);
        String known = settled ? l.displayName() : "";   // else the name as the bill prints it
        p.setMedicineName(!known.isEmpty() ? known : l.nameOnBill == null ? "" : l.nameOnBill);
        p.setCompanyName(l.medicineId > 0 && l.medicineCompany != null ? l.medicineCompany : l.company != null ? l.company : "");
        p.setPackSize(l.packSize > 0 ? l.packSize : Math.max(1, l.newPackSize));
        p.setBatchNumber(BatchRules.normaliseBatchNo(l.batch));
        p.setMfgDate(l.mfgDate);
        p.setExpiryDate(l.expiry == null ? null : BatchRules.monthEnd(l.expiry));
        p.setQuantity(z(l.qty));
        p.setBonusQuantity(z(l.bonus));
        p.setPurchasePrice(z(l.tradePrice));
        p.setMrp(l.mrp);
        p.setSalePrice(l.salePrice != null ? l.salePrice : l.mrp);
        p.setCorrectExpiry(l.correctExpiry);
        p.setDiscountAmount(l.discountAmt);
        p.setDiscountPercent(l.discountAmt != null ? percent(l.discountAmt, p.getTpAmount()) : z(l.discountPct));
        p.setSalesTaxAmount(l.salesTaxAmt);
        p.setTaxPercent(l.salesTaxAmt != null ? percent(l.salesTaxAmt, p.getTaxableAmount()) : z(l.taxPct));
        p.setFurtherTaxAmount(l.furtherTaxAmt);
        p.setFurtherTaxPercent(l.furtherTaxAmt != null ? percent(l.furtherTaxAmt, p.getTaxableAmount()) : null);
        p.setAdvanceTaxAmount(l.advanceTaxAmt);
        p.setAdvanceTaxPercent(l.advanceTaxAmt != null ? percent(l.advanceTaxAmt, p.getAdvanceTaxBase()) : null);
        p.setTotalAmount(p.getNetAmount());
        return p;
    }

    /** Puts a line changed (or added) by a person on the draft: everything on it counts as looked at. */
    static void put(PurchaseItem p, BillDraft.Line l) {
        if (p.getMedicineId() > 0 && p.getMedicineId() != l.medicineId) {
            l.medicineId = p.getMedicineId();
            l.matchedBy = "MANUAL";
        }
        if (l.medicineId > 0) {
            l.medicineName = p.getMedicineName();
            l.medicineCompany = p.getCompanyName();
            l.packSize = p.getPackSize();
            l.match = BillDraft.MATCHED;
            l.confirmed.remove(Field.NEW_MEDICINE);
        }
        l.batch = p.getBatchNumber();
        l.mfgDate = p.getMfgDate();
        l.expiry = p.getExpiryDate();
        l.qty = p.getQuantity();
        l.bonus = p.getBonusQuantity();
        l.tradePrice = p.getPurchasePrice();
        l.mrp = p.getMrp();
        l.mrpFromRecord = false;
        l.salePrice = p.getSalePrice();
        l.correctExpiry = p.isCorrectExpiry();
        l.discountPct = p.getDiscountPercent();
        l.discountAmt = p.getDiscountAmount();
        l.taxPct = p.getTaxPercent();
        l.salesTaxAmt = p.getSalesTaxAmount();
        l.furtherTaxAmt = p.getFurtherTax().signum() == 0 ? null : p.getFurtherTax();
        l.advanceTaxAmt = p.getAdvanceTax().signum() == 0 ? null : p.getAdvanceTax();
        for (String f : ALL_FIELDS) l.confirm(f);
    }

    /** A line the person added that the reader did not see. */
    static BillDraft.Line added(PurchaseItem p) {
        BillDraft.Line l = new BillDraft.Line();
        l.nameOnBill = "";
        l.confidence = "high";
        put(p, l);
        return l;
    }

    private static BigDecimal percent(BigDecimal amount, BigDecimal of) {
        return of == null || of.signum() <= 0 ? BigDecimal.ZERO
                : amount.multiply(BigDecimal.valueOf(100)).divide(of, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal z(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }
}
