package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** Stock sent from one branch to another (DISPATCHED → RECEIVED, or CANCELLED). */
public class StockTransfer {
    private long id;
    private String transferNo;
    private String fromBranch;
    private String toBranch;
    private String status;
    private String notes;
    private String createdBy;
    private LocalDateTime createdAt;
    private String receivedBy;
    private LocalDateTime receivedAt;
    private java.util.List<StockTransferItem> items = new java.util.ArrayList<>();

    public long getId() { return id; }
    public void setId(long v) { this.id = v; }
    public String getTransferNo() { return transferNo; }
    public void setTransferNo(String v) { this.transferNo = v; }
    public String getFromBranch() { return fromBranch; }
    public void setFromBranch(String v) { this.fromBranch = v; }
    public String getToBranch() { return toBranch; }
    public void setToBranch(String v) { this.toBranch = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { this.status = v; }
    public String getNotes() { return notes; }
    public void setNotes(String v) { this.notes = v; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String v) { this.createdBy = v; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime v) { this.createdAt = v; }
    public String getReceivedBy() { return receivedBy; }
    public void setReceivedBy(String v) { this.receivedBy = v; }
    public LocalDateTime getReceivedAt() { return receivedAt; }
    public void setReceivedAt(LocalDateTime v) { this.receivedAt = v; }
    public java.util.List<StockTransferItem> getItems() { return items; }
    public void setItems(java.util.List<StockTransferItem> v) { this.items = v; }
}
