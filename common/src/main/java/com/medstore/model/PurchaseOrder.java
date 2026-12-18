package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class PurchaseOrder {

    private long              id;
    private String            orderNumber;
    private LocalDateTime     orderDate;
    private long              supplierId;
    private String            supplierName;
    private String            supplierPhone;
    private String            status;           // DRAFT, SENT, RECEIVED, CANCELLED
    private BigDecimal        totalAmount;
    private String            notes;
    private String            branchCode;
    private String            createdBy;
    private LocalDateTime     createdAt;
    private List<PurchaseOrderItem> items = new ArrayList<>();

    // ── Getters / Setters ──────────────────────────────────────────────────────

    public long              getId()                               { return id; }
    public void              setId(long id)                        { this.id = id; }

    public String            getOrderNumber()                      { return orderNumber; }
    public void              setOrderNumber(String v)              { this.orderNumber = v; }

    public LocalDateTime     getOrderDate()                        { return orderDate; }
    public void              setOrderDate(LocalDateTime v)         { this.orderDate = v; }

    public long              getSupplierId()                       { return supplierId; }
    public void              setSupplierId(long v)                 { this.supplierId = v; }

    public String            getSupplierName()                     { return supplierName; }
    public void              setSupplierName(String v)             { this.supplierName = v; }

    public String            getSupplierPhone()                    { return supplierPhone; }
    public void              setSupplierPhone(String v)            { this.supplierPhone = v; }

    public String            getStatus()                           { return status; }
    public void              setStatus(String v)                   { this.status = v; }

    public BigDecimal        getTotalAmount()                      { return totalAmount; }
    public void              setTotalAmount(BigDecimal v)          { this.totalAmount = v; }

    public String            getNotes()                            { return notes; }
    public void              setNotes(String v)                    { this.notes = v; }

    public String            getBranchCode()                       { return branchCode; }
    public void              setBranchCode(String v)               { this.branchCode = v; }

    public String            getCreatedBy()                        { return createdBy; }
    public void              setCreatedBy(String v)                { this.createdBy = v; }

    public LocalDateTime     getCreatedAt()                        { return createdAt; }
    public void              setCreatedAt(LocalDateTime v)         { this.createdAt = v; }

    public List<PurchaseOrderItem> getItems()                      { return items; }
    public void              setItems(List<PurchaseOrderItem> v)   { this.items = v; }

    public boolean isDraft()    { return "DRAFT".equals(status); }
    public boolean isSent()     { return "SENT".equals(status); }

    /** Re-sums item totals. */
    public void recalcTotal() {
        totalAmount = items.stream()
            .map(PurchaseOrderItem::getLineTotal)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Override
    public String toString() {
        return (supplierName != null ? supplierName : "Order") + " — " + (items.size()) + " item(s)";
    }

    /** Branch the stock is for (registered at the main branch, which is branchCode). */
    private String forBranch;
    public String getForBranch()          { return forBranch; }
    public void   setForBranch(String b)  { this.forBranch = b; }
}
