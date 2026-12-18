package com.medstore.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

public class BillItem {
    private long       id;
    private long       billId;
    private long       medicineId;
    private String     medicineName;
    private String     barcode;
    private String     batchNumber;
    private BigDecimal quantity;
    private BigDecimal unitPrice;
    private BigDecimal discountPercent;
    private BigDecimal taxPercent;
    private BigDecimal lineTotal;
    // STRIP or PACK: what the quantity counts (whole numbers only)
    private String     saleUnit = SaleUnits.PACK;
    // transient — set by the server from the medicine: loose = sold by strip, packSize = strips per pack
    private boolean    loose    = false;
    private int        packSize = 1;
    // Batch the line is sold from (null = the server picks first-expiry-first-out)
    private Long       batchId;
    // Expiry of that batch, shown on the bill and the receipt
    private java.time.LocalDate expiryDate;
    // true = the cashier typed the price; false = the batch's own selling price is charged
    private boolean    manualPrice = false;

    // ── computed ──────────────────────────────────────────────────────────────

    public void recalculate() {
        if (quantity == null || unitPrice == null) return;

        BigDecimal gross = quantity.multiply(unitPrice);

        BigDecimal discAmt = BigDecimal.ZERO;
        if (discountPercent != null && discountPercent.compareTo(BigDecimal.ZERO) > 0) {
            discAmt = gross.multiply(discountPercent).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        }

        BigDecimal afterDiscount = gross.subtract(discAmt);

        BigDecimal taxAmt = BigDecimal.ZERO;
        if (taxPercent != null && taxPercent.compareTo(BigDecimal.ZERO) > 0) {
            taxAmt = afterDiscount.multiply(taxPercent).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        }

        lineTotal = afterDiscount.add(taxAmt).setScale(2, RoundingMode.HALF_UP);
    }

    // ── getters / setters ─────────────────────────────────────────────────────

    public long       getId()              { return id; }
    public void       setId(long id)       { this.id = id; }

    public long       getBillId()          { return billId; }
    public void       setBillId(long b)    { this.billId = b; }

    public long       getMedicineId()      { return medicineId; }
    public void       setMedicineId(long m){ this.medicineId = m; }

    public String     getMedicineName()    { return medicineName; }
    public void       setMedicineName(String m){ this.medicineName = m; }

    public String     getBarcode()         { return barcode; }
    public void       setBarcode(String b) { this.barcode = b; }

    public String     getBatchNumber()     { return batchNumber; }
    public void       setBatchNumber(String b){ this.batchNumber = b; }

    public BigDecimal getQuantity()        { return quantity; }
    public void       setQuantity(BigDecimal q){ this.quantity = q; }

    public BigDecimal getUnitPrice()       { return unitPrice; }
    public void       setUnitPrice(BigDecimal u){ this.unitPrice = u; }

    public BigDecimal getDiscountPercent() { return discountPercent; }
    public void       setDiscountPercent(BigDecimal d){ this.discountPercent = d; }

    public BigDecimal getTaxPercent()      { return taxPercent; }
    public void       setTaxPercent(BigDecimal t){ this.taxPercent = t; }

    public BigDecimal getLineTotal()       { return lineTotal; }
    public void       setLineTotal(BigDecimal l){ this.lineTotal = l; }

    public String     getSaleUnit()        { return SaleUnits.unit(saleUnit); }
    public void       setSaleUnit(String u){ this.saleUnit = SaleUnits.unit(u); }
    public boolean    isStrip()            { return SaleUnits.STRIP.equals(getSaleUnit()); }
    public boolean    isLoose()            { return loose; }
    public void       setLoose(boolean l)  { this.loose = l; }

    public int        getPackSize()        { return packSize; }
    public void       setPackSize(int p)   { this.packSize = p > 0 ? p : 1; }

    public Long       getBatchId()         { return batchId; }
    public void       setBatchId(Long b)   { this.batchId = b; }

    public java.time.LocalDate getExpiryDate() { return expiryDate; }
    public void       setExpiryDate(java.time.LocalDate d) { this.expiryDate = d; }

    public boolean    isManualPrice()      { return manualPrice; }
    public void       setManualPrice(boolean m) { this.manualPrice = m; }
}
