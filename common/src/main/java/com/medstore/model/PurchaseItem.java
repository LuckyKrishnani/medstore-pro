package com.medstore.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

public class PurchaseItem {
    private long       id;
    private long       purchaseId;
    private long       medicineId;
    private String     medicineName;
    private String     batchNumber;
    private LocalDate  expiryDate;
    private BigDecimal quantity;
    private BigDecimal bonusQuantity;
    private BigDecimal purchasePrice;
    private BigDecimal discountPercent;
    private BigDecimal taxPercent;
    private BigDecimal totalAmount;
    private int        packSize;        // tablets/units per pack
    private BigDecimal salePrice;    // selling price to set in inventory
    private BigDecimal mrp;          // maximum retail price to set in inventory
    private String companyName;      // transient — not persisted, set from medicine.manufacturer during UI
    private String mfgDate;          // manufacturing date string e.g. "03/2026" — persisted in purchase_items

    // ── getters / setters ──────────────────────────────────────────────────

    public long       getId()                         { return id; }
    public void       setId(long id)                  { this.id = id; }

    public long       getPurchaseId()                 { return purchaseId; }
    public void       setPurchaseId(long p)           { this.purchaseId = p; }

    public long       getMedicineId()                 { return medicineId; }
    public void       setMedicineId(long m)           { this.medicineId = m; }

    public String     getMedicineName()               { return medicineName; }
    public void       setMedicineName(String n)       { this.medicineName = n; }

    public String     getBatchNumber()                { return batchNumber; }
    public void       setBatchNumber(String b)        { this.batchNumber = b; }

    public LocalDate  getExpiryDate()                 { return expiryDate; }
    public void       setExpiryDate(LocalDate d)      { this.expiryDate = d; }

    public BigDecimal getQuantity()                   { return quantity; }
    public void       setQuantity(BigDecimal q)       { this.quantity = q; }

    public BigDecimal getBonusQuantity()              { return bonusQuantity; }
    public void       setBonusQuantity(BigDecimal b)  { this.bonusQuantity = b; }

    public BigDecimal getPurchasePrice()              { return purchasePrice; }
    public void       setPurchasePrice(BigDecimal p)  { this.purchasePrice = p; }

    public BigDecimal getDiscountPercent()            { return discountPercent; }
    public void       setDiscountPercent(BigDecimal d){ this.discountPercent = d; }

    public BigDecimal getTaxPercent()                 { return taxPercent; }
    public void       setTaxPercent(BigDecimal t)     { this.taxPercent = t; }

    public BigDecimal getTotalAmount()                { return totalAmount; }
    public void       setTotalAmount(BigDecimal t)    { this.totalAmount = t; }

    public int        getPackSize()                   { return packSize; }
    public void       setPackSize(int p)              { this.packSize = p; }

    public BigDecimal getSalePrice()                  { return salePrice; }
    public void       setSalePrice(BigDecimal s)      { this.salePrice = s; }

    public BigDecimal getMrp()                        { return mrp; }
    public void       setMrp(BigDecimal m)            { this.mrp = m; }

    public String     getCompanyName()                { return companyName; }
    public void       setCompanyName(String c)        { this.companyName = c; }

    public String     getMfgDate()                    { return mfgDate; }
    public void       setMfgDate(String d)            { this.mfgDate = d; }

    // ── Auto-calculated fields ─────────────────────────────────────────────

    /** Net qty received including bonus */
    public BigDecimal getTotalReceivedQty() {
        BigDecimal bq = bonusQuantity != null ? bonusQuantity : BigDecimal.ZERO;
        BigDecimal q  = quantity      != null ? quantity      : BigDecimal.ZERO;
        return q.add(bq);
    }

    /** Price ÷ Pack Size = cost per tablet/unit */
    public BigDecimal getUnitPrice() {
        if (purchasePrice == null || packSize <= 0) return BigDecimal.ZERO;
        return purchasePrice.divide(BigDecimal.valueOf(packSize), 4, RoundingMode.HALF_UP);
    }

    /** Qty + Bonus = total packs received */
    public BigDecimal getTotalPacks() {
        BigDecimal q = quantity     != null ? quantity     : BigDecimal.ZERO;
        BigDecimal b = bonusQuantity != null ? bonusQuantity : BigDecimal.ZERO;
        return q.add(b);
    }

    /** (Qty + Bonus) × Pack Size = total units/tablets */
    public BigDecimal getTotalUnits() {
        return getTotalPacks().multiply(BigDecimal.valueOf(Math.max(1, packSize)));
    }

    /** Qty × Purchase Price (gross, before discount/tax) */
    public BigDecimal getTpAmount() {
        BigDecimal q = quantity      != null ? quantity      : BigDecimal.ZERO;
        BigDecimal p = purchasePrice != null ? purchasePrice : BigDecimal.ZERO;
        return q.multiply(p).setScale(2, RoundingMode.HALF_UP);
    }

    /** Discount in rupees: the amount typed on the bill, or Disc % of Qty × TP. */
    public BigDecimal getDiscount() {
        if (discountAmount != null) return discountAmount.setScale(2, RoundingMode.HALF_UP);
        return discountPercent != null
            ? getTpAmount().multiply(discountPercent).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
            : BigDecimal.ZERO;
    }

    /** Qty × TP less the discount: the value Sales Tax and Further Tax are worked out on. */
    public BigDecimal getTaxableAmount() {
        return getTpAmount().subtract(getDiscount());
    }

    /** Advance Tax in rupees: the amount typed on the bill, or Advance Tax % of the value with Sales and Further Tax. */
    public BigDecimal getAdvanceTax() {
        if (advanceTaxAmount != null) return advanceTaxAmount.setScale(2, RoundingMode.HALF_UP);
        return advanceTaxPercent != null
            ? getAdvanceTaxBase().multiply(advanceTaxPercent).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
            : BigDecimal.ZERO;
    }

    /** What Advance Tax is worked out on: the line after discount, with Sales Tax and Further Tax. */
    public BigDecimal getAdvanceTaxBase() {
        return getTaxableAmount().add(getSalesTax()).add(getFurtherTax());
    }

    /** Sales Tax in rupees: the amount typed on the bill, or Sales Tax % of the taxable value. */
    public BigDecimal getSalesTax() {
        return taxAmount(salesTaxAmount, taxPercent);
    }

    /** Further Tax in rupees: the amount typed on the bill, or Further Tax % of the taxable value. */
    public BigDecimal getFurtherTax() {
        return taxAmount(furtherTaxAmount, furtherTaxPercent);
    }

    private BigDecimal taxAmount(BigDecimal amount, BigDecimal pct) {
        if (amount != null) return amount.setScale(2, RoundingMode.HALF_UP);
        return pct != null
            ? getTaxableAmount().multiply(pct).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP)
            : BigDecimal.ZERO;
    }

    /** TP Amount − Discount + Sales Tax + Further Tax + Advance Tax */
    public BigDecimal getNetAmount() {
        return getAdvanceTaxBase().add(getAdvanceTax()).setScale(2, RoundingMode.HALF_UP);
    }

    /** Discount in rupees as on the bill; null = worked out from Disc %. */
    private BigDecimal discountAmount;
    /** Advance Tax on this line, as % or in rupees as on the bill (amount null = worked out from the %). */
    private BigDecimal advanceTaxPercent;
    private BigDecimal advanceTaxAmount;
    public BigDecimal getDiscountAmount()               { return discountAmount; }
    public void setDiscountAmount(BigDecimal v)         { this.discountAmount = v; }
    public BigDecimal getAdvanceTaxPercent()            { return advanceTaxPercent; }
    public void setAdvanceTaxPercent(BigDecimal v)      { this.advanceTaxPercent = v; }
    public BigDecimal getAdvanceTaxAmount()             { return advanceTaxAmount; }
    public void setAdvanceTaxAmount(BigDecimal v)       { this.advanceTaxAmount = v; }

    /** Further Tax % on this line (Sales Tax % is taxPercent). */
    private BigDecimal furtherTaxPercent;
    /** Sales Tax / Further Tax in rupees as on the bill; null = worked out from the %. */
    private BigDecimal salesTaxAmount;
    private BigDecimal furtherTaxAmount;
    public BigDecimal getFurtherTaxPercent()            { return furtherTaxPercent; }
    public void setFurtherTaxPercent(BigDecimal v)      { this.furtherTaxPercent = v; }
    public BigDecimal getSalesTaxAmount()               { return salesTaxAmount; }
    public void setSalesTaxAmount(BigDecimal v)         { this.salesTaxAmount = v; }
    public BigDecimal getFurtherTaxAmount()             { return furtherTaxAmount; }
    public void setFurtherTaxAmount(BigDecimal v)       { this.furtherTaxAmount = v; }

    /** The user confirmed: same batch number already on the shelf with another expiry is the same batch, correct its expiry. */
    private boolean correctExpiry;
    /** Selling price per strip for this batch (null = pack price / strips per pack). */
    private BigDecimal stripPrice;
    public boolean isCorrectExpiry()                { return correctExpiry; }
    public void setCorrectExpiry(boolean b)         { this.correctExpiry = b; }
    public BigDecimal getStripPrice()               { return stripPrice; }
    public void setStripPrice(BigDecimal v)         { this.stripPrice = v; }
}
