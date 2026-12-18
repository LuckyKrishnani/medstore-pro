package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** One batch line of a stock transfer. */
public class StockTransferItem {
    private long id;
    private long transferId;
    private long fromMedicineId;
    private Long fromBatchId;
    private Long toMedicineId;
    private String medicineName;
    private String barcode;
    private String batchNumber;
    private LocalDate expiryDate;
    private BigDecimal quantity;
    private BigDecimal purchasePrice;
    private BigDecimal mrp;

    public long getId() { return id; }
    public void setId(long v) { this.id = v; }
    public long getTransferId() { return transferId; }
    public void setTransferId(long v) { this.transferId = v; }
    public long getFromMedicineId() { return fromMedicineId; }
    public void setFromMedicineId(long v) { this.fromMedicineId = v; }
    public Long getFromBatchId() { return fromBatchId; }
    public void setFromBatchId(Long v) { this.fromBatchId = v; }
    public Long getToMedicineId() { return toMedicineId; }
    public void setToMedicineId(Long v) { this.toMedicineId = v; }
    public String getMedicineName() { return medicineName; }
    public void setMedicineName(String v) { this.medicineName = v; }
    public String getBarcode() { return barcode; }
    public void setBarcode(String v) { this.barcode = v; }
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
}
