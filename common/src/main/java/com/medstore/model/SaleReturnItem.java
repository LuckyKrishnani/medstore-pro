package com.medstore.model;

import java.math.BigDecimal;

public class SaleReturnItem {
    private long       id;
    private long       returnId;
    private long       medicineId;
    private String     medicineName;
    private BigDecimal quantity;
    private BigDecimal salePrice;
    private BigDecimal totalAmount;

    public long       getId()                       { return id; }
    public void       setId(long id)                { this.id = id; }

    public long       getReturnId()                 { return returnId; }
    public void       setReturnId(long r)           { this.returnId = r; }

    public long       getMedicineId()               { return medicineId; }
    public void       setMedicineId(long m)         { this.medicineId = m; }

    public String     getMedicineName()             { return medicineName; }
    public void       setMedicineName(String n)     { this.medicineName = n; }

    public BigDecimal getQuantity()                 { return quantity; }
    public void       setQuantity(BigDecimal q)     { this.quantity = q; }

    public BigDecimal getSalePrice()                { return salePrice; }
    public void       setSalePrice(BigDecimal p)    { this.salePrice = p; }

    public BigDecimal getTotalAmount()              { return totalAmount; }
    public void       setTotalAmount(BigDecimal t)  { this.totalAmount = t; }

    /** Batch the returned stock goes back into (required when the sale spanned several batches). */
    private Long batchId;
    /** Expiry the customer's pack shows, for old bills with no batch record (finds the batch). */
    private java.time.LocalDate expiryDate;
    public Long getBatchId()                        { return batchId; }
    public void setBatchId(Long b)                  { this.batchId = b; }
    public java.time.LocalDate getExpiryDate()      { return expiryDate; }
    public void setExpiryDate(java.time.LocalDate d){ this.expiryDate = d; }

    /** The bill line being returned (required). */
    private Long billItemId;
    /** STRIP or PACK, as on the bill line. */
    private String saleUnit = SaleUnits.PACK;
    /** True only when every condition was checked: not cut, not opened, not damaged, batch/expiry readable, not expired. */
    private boolean conditionOk;
    /** The checks the cashier ticked. */
    private String conditionNotes;
    public Long getBillItemId()                     { return billItemId; }
    public void setBillItemId(Long v)               { this.billItemId = v; }
    public String getSaleUnit()                     { return SaleUnits.unit(saleUnit); }
    public void setSaleUnit(String v)               { this.saleUnit = SaleUnits.unit(v); }
    public boolean isConditionOk()                  { return conditionOk; }
    public void setConditionOk(boolean v)           { this.conditionOk = v; }
    public String getConditionNotes()               { return conditionNotes; }
    public void setConditionNotes(String v)         { this.conditionNotes = v; }
}
