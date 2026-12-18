package com.medstore.model;

import java.math.BigDecimal;

public class SupplierReturnItem {

    private long       id;
    private long       returnId;
    private long       medicineId;
    private String     medicineName;
    private String     batchNumber;
    private BigDecimal quantity;
    private BigDecimal purchasePrice;
    private BigDecimal totalAmount;

    // ── Getters / Setters ─────────────────────────────────────────────────────

    public long getId()                      { return id; }
    public void setId(long id)               { this.id = id; }
    public long getReturnId()                { return returnId; }
    public void setReturnId(long v)          { this.returnId = v; }
    public long getMedicineId()              { return medicineId; }
    public void setMedicineId(long v)        { this.medicineId = v; }
    public String getMedicineName()          { return medicineName; }
    public void setMedicineName(String v)    { this.medicineName = v; }
    public String getBatchNumber()           { return batchNumber; }
    public void setBatchNumber(String v)     { this.batchNumber = v; }
    public BigDecimal getQuantity()          { return quantity; }
    public void setQuantity(BigDecimal v)    { this.quantity = v; }
    public BigDecimal getPurchasePrice()     { return purchasePrice; }
    public void setPurchasePrice(BigDecimal v){ this.purchasePrice = v; }
    public BigDecimal getTotalAmount()       { return totalAmount; }
    public void setTotalAmount(BigDecimal v) { this.totalAmount = v; }

    public void recalculate() {
        if (quantity != null && purchasePrice != null)
            totalAmount = quantity.multiply(purchasePrice)
                                  .setScale(2, java.math.RoundingMode.HALF_UP);
    }

    /** The exact batch being sent back (null = any batch with this number, oldest first). */
    private Long batchId;
    private java.time.LocalDate expiryDate;
    public Long getBatchId()                        { return batchId; }
    public void setBatchId(Long b)                  { this.batchId = b; }
    public java.time.LocalDate getExpiryDate()      { return expiryDate; }
    public void setExpiryDate(java.time.LocalDate d){ this.expiryDate = d; }
}
