package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** One batch of a medicine in a branch: its own quantity, expiry and prices. */
public class MedicineBatch {
    private long id;
    private long medicineId;
    private String medicineName;
    private String branchCode;
    private String batchNumber;
    private LocalDate expiryDate;
    private BigDecimal quantity;
    private BigDecimal purchasePrice;
    private BigDecimal mrp;
    private String source;
    private LocalDateTime receivedAt;
    private BigDecimal salePrice;
    private BigDecimal stripPrice;   // strip price set for this batch (null = pack price / strips)
    private Long supplierId;
    private String supplierName;
    private String purchaseRef;

    public long getId() { return id; }
    public void setId(long v) { this.id = v; }
    /** Strips per pack of the medicine (1 = pack only): for showing the quantity as packs + strips. */
    private int perPack = 1;
    public int getPerPack() { return perPack; }
    public void setPerPack(int v) { this.perPack = v <= 0 ? 1 : v; }
    public String quantityText() { return SaleUnits.describe(getQuantity(), perPack); }
    public String getMedicineName() { return medicineName; }
    public void setMedicineName(String v) { this.medicineName = v; }
    public long getMedicineId() { return medicineId; }
    public void setMedicineId(long v) { this.medicineId = v; }
    public String getBranchCode() { return branchCode; }
    public void setBranchCode(String v) { this.branchCode = v; }
    public String getBatchNumber() { return batchNumber; }
    public void setBatchNumber(String v) { this.batchNumber = v; }
    public LocalDate getExpiryDate() { return expiryDate; }
    public void setExpiryDate(LocalDate v) { this.expiryDate = v; }
    public BigDecimal getQuantity() { return quantity; }
    public void setQuantity(BigDecimal v) { this.quantity = v; }
    public BigDecimal getPurchasePrice() { return purchasePrice; }
    public void setPurchasePrice(BigDecimal v) { this.purchasePrice = v; }
    public BigDecimal getMrp() { return mrp; }
    public void setMrp(BigDecimal v) { this.mrp = v; }
    public String getSource() { return source; }
    public void setSource(String v) { this.source = v; }
    public LocalDateTime getReceivedAt() { return receivedAt; }
    public void setReceivedAt(LocalDateTime v) { this.receivedAt = v; }
    public BigDecimal getSalePrice() { return salePrice; }
    public void setSalePrice(BigDecimal v) { this.salePrice = v; }
    public BigDecimal getStripPrice() { return stripPrice; }
    public void setStripPrice(BigDecimal v) { this.stripPrice = v; }
    public Long getSupplierId() { return supplierId; }
    public void setSupplierId(Long v) { this.supplierId = v; }
    public String getSupplierName() { return supplierName; }
    public void setSupplierName(String v) { this.supplierName = v; }
    public String getPurchaseRef() { return purchaseRef; }
    public void setPurchaseRef(String v) { this.purchaseRef = v; }
    public boolean isExpired() { return expiryDate != null && expiryDate.isBefore(java.time.LocalDate.now()); }
}
