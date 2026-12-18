package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class SupplierReturn {

    private long          id;
    private String        returnNumber;
    private LocalDateTime returnDate;
    private Long          supplierId;
    private String        supplierName;
    private String        purchaseRef;
    private BigDecimal    totalAmount;
    private String        refundMethod;  // CASH, CREDIT, ADJUSTMENT
    private String        reason;
    private String        status;        // COMPLETED, CANCELLED
    private String        branchCode;
    private String        createdBy;
    private LocalDateTime createdAt;
    private List<SupplierReturnItem> items = new ArrayList<>();

    // ── Getters / Setters ─────────────────────────────────────────────────────

    public long getId()                              { return id; }
    public void setId(long id)                       { this.id = id; }
    public String getReturnNumber()                  { return returnNumber; }
    public void setReturnNumber(String v)            { this.returnNumber = v; }
    public LocalDateTime getReturnDate()             { return returnDate; }
    public void setReturnDate(LocalDateTime v)       { this.returnDate = v; }
    public Long getSupplierId()                      { return supplierId; }
    public void setSupplierId(Long v)                { this.supplierId = v; }
    public String getSupplierName()                  { return supplierName; }
    public void setSupplierName(String v)            { this.supplierName = v; }
    public String getPurchaseRef()                   { return purchaseRef; }
    public void setPurchaseRef(String v)             { this.purchaseRef = v; }
    public BigDecimal getTotalAmount()               { return totalAmount; }
    public void setTotalAmount(BigDecimal v)         { this.totalAmount = v; }
    public String getRefundMethod()                  { return refundMethod; }
    public void setRefundMethod(String v)            { this.refundMethod = v; }
    public String getReason()                        { return reason; }
    public void setReason(String v)                  { this.reason = v; }
    public String getStatus()                        { return status; }
    public void setStatus(String v)                  { this.status = v; }
    public String getBranchCode()                    { return branchCode; }
    public void setBranchCode(String v)              { this.branchCode = v; }
    public String getCreatedBy()                     { return createdBy; }
    public void setCreatedBy(String v)               { this.createdBy = v; }
    public LocalDateTime getCreatedAt()              { return createdAt; }
    public void setCreatedAt(LocalDateTime v)        { this.createdAt = v; }
    public List<SupplierReturnItem> getItems()       { return items; }
    public void setItems(List<SupplierReturnItem> v) { this.items = v; }
}
