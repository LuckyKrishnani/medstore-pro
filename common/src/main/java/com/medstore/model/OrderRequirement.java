package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * One line a branch needs ordered. Branches record requirements and send them to the main branch;
 * there the Order Registerer registers them in a purchase order with any distributor.
 * Status: REQUESTED → ORDERED → RECEIVED (or CANCELLED).
 */
public class OrderRequirement {

    public static final String REQUESTED = "REQUESTED";
    public static final String ORDERED   = "ORDERED";
    public static final String RECEIVED  = "RECEIVED";
    public static final String CANCELLED = "CANCELLED";

    private long          id;
    private String        branchCode;       // the branch that needs the stock
    private long          medicineId;       // that branch's medicine row
    private String        medicineName;
    private String        manufacturer;
    private BigDecimal    quantity;
    private BigDecimal    currentStock;     // at the time of the request
    private String        status = REQUESTED;
    private String        notes;
    private String        createdBy;
    private LocalDateTime createdAt;
    private Long          purchaseOrderId;  // set when registered
    private String        orderNumber;      // purchase order number, for display
    private String        supplierName;     // distributor it was ordered from

    public long          getId()                 { return id; }
    public void          setId(long v)           { id = v; }
    public String        getBranchCode()         { return branchCode; }
    public void          setBranchCode(String v) { branchCode = v; }
    public long          getMedicineId()         { return medicineId; }
    public void          setMedicineId(long v)   { medicineId = v; }
    public String        getMedicineName()       { return medicineName; }
    public void          setMedicineName(String v) { medicineName = v; }
    public String        getManufacturer()       { return manufacturer; }
    public void          setManufacturer(String v) { manufacturer = v; }
    public BigDecimal    getQuantity()           { return quantity; }
    public void          setQuantity(BigDecimal v) { quantity = v; }
    public BigDecimal    getCurrentStock()       { return currentStock; }
    public void          setCurrentStock(BigDecimal v) { currentStock = v; }
    public String        getStatus()             { return status; }
    public void          setStatus(String v)     { status = v; }
    public String        getNotes()              { return notes; }
    public void          setNotes(String v)      { notes = v; }
    public String        getCreatedBy()          { return createdBy; }
    public void          setCreatedBy(String v)  { createdBy = v; }
    public LocalDateTime getCreatedAt()          { return createdAt; }
    public void          setCreatedAt(LocalDateTime v) { createdAt = v; }
    public Long          getPurchaseOrderId()    { return purchaseOrderId; }
    public void          setPurchaseOrderId(Long v) { purchaseOrderId = v; }
    public String        getOrderNumber()        { return orderNumber; }
    public void          setOrderNumber(String v) { orderNumber = v; }
    public String        getSupplierName()       { return supplierName; }
    public void          setSupplierName(String v) { supplierName = v; }
}
