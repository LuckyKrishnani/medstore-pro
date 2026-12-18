package com.medstore.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

public class MedicineSupplier {

    private long       id;
    private long       medicineId;
    private String     medicineName;   // JOIN convenience
    private long       supplierId;
    private String     supplierName;   // JOIN convenience
    private String     supplierPhone;  // JOIN convenience
    private BigDecimal purchasePrice;
    private BigDecimal purchaseDiscount;
    private boolean    preferred;
    private String     notes;

    // ── Getters / Setters ──────────────────────────────────────────────────────

    public long       getId()                            { return id; }
    public void       setId(long id)                     { this.id = id; }

    public long       getMedicineId()                    { return medicineId; }
    public void       setMedicineId(long v)              { this.medicineId = v; }

    public String     getMedicineName()                  { return medicineName; }
    public void       setMedicineName(String v)          { this.medicineName = v; }

    public long       getSupplierId()                    { return supplierId; }
    public void       setSupplierId(long v)              { this.supplierId = v; }

    public String     getSupplierName()                  { return supplierName; }
    public void       setSupplierName(String v)          { this.supplierName = v; }

    public String     getSupplierPhone()                 { return supplierPhone; }
    public void       setSupplierPhone(String v)         { this.supplierPhone = v; }

    public BigDecimal getPurchasePrice()                 { return purchasePrice; }
    public void       setPurchasePrice(BigDecimal v)     { this.purchasePrice = v; }

    public BigDecimal getPurchaseDiscount()              { return purchaseDiscount; }
    public void       setPurchaseDiscount(BigDecimal v)  { this.purchaseDiscount = v; }

    public boolean    isPreferred()                      { return preferred; }
    public void       setPreferred(boolean v)            { this.preferred = v; }

    public String     getNotes()                         { return notes; }
    public void       setNotes(String v)                 { this.notes = v; }

    /** Effective price after discount. */
    public BigDecimal getEffectivePrice() {
        if (purchasePrice == null) return BigDecimal.ZERO;
        BigDecimal disc = purchaseDiscount != null ? purchaseDiscount : BigDecimal.ZERO;
        if (disc.compareTo(BigDecimal.ZERO) <= 0) return purchasePrice;
        return purchasePrice.multiply(BigDecimal.ONE.subtract(disc.divide(new BigDecimal("100"), 4, RoundingMode.HALF_UP)))
                            .setScale(2, RoundingMode.HALF_UP);
    }

    @Override
    public String toString() {
        return supplierName != null ? supplierName : "Supplier #" + supplierId;
    }
}
