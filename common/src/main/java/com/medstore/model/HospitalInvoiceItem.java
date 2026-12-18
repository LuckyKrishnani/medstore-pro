package com.medstore.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

public class HospitalInvoiceItem {
    private long       id;
    private long       invoiceId;
    private long       medicineId;
    private String     description;
    private String     pakSize;
    private String     mfgComp;
    private String     batchNo;
    private String     mfgDate;
    private String     expDate;
    private BigDecimal qty;
    private BigDecimal rate;
    private BigDecimal amount;
    private int        sortOrder;

    public long       getId()                     { return id; }
    public void       setId(long v)               { this.id = v; }

    public long       getInvoiceId()              { return invoiceId; }
    public void       setInvoiceId(long v)        { this.invoiceId = v; }

    public long       getMedicineId()             { return medicineId; }
    public void       setMedicineId(long v)       { this.medicineId = v; }

    public String     getDescription()            { return description; }
    public void       setDescription(String v)    { this.description = v; }

    public String     getPakSize()                { return pakSize; }
    public void       setPakSize(String v)        { this.pakSize = v; }

    public String     getMfgComp()                { return mfgComp; }
    public void       setMfgComp(String v)        { this.mfgComp = v; }

    public String     getBatchNo()                { return batchNo; }
    public void       setBatchNo(String v)        { this.batchNo = v; }

    public String     getMfgDate()                { return mfgDate; }
    public void       setMfgDate(String v)        { this.mfgDate = v; }

    public String     getExpDate()                { return expDate; }
    public void       setExpDate(String v)        { this.expDate = v; }

    public BigDecimal getQty()                    { return qty; }
    public void       setQty(BigDecimal v)        { this.qty = v; recalc(); }

    public BigDecimal getRate()                   { return rate; }
    public void       setRate(BigDecimal v)       { this.rate = v; recalc(); }

    public BigDecimal getAmount()                 { return amount; }
    public void       setAmount(BigDecimal v)     { this.amount = v; }

    public int        getSortOrder()              { return sortOrder; }
    public void       setSortOrder(int v)         { this.sortOrder = v; }

    public BigDecimal calcAmount() {
        if (qty == null || rate == null) return BigDecimal.ZERO;
        return qty.multiply(rate).setScale(2, RoundingMode.HALF_UP);
    }

    private void recalc() { amount = calcAmount(); }

    /** The stock batch this line was supplied from (null on invoices made before batch tracking). */
    private Long batchId;
    public Long getBatchId()          { return batchId; }
    public void setBatchId(Long b)    { this.batchId = b; }

    /** STRIP or PACK: what qty counts (whole numbers only when a medicine is linked). */
    private String saleUnit = SaleUnits.PACK;
    public String getSaleUnit()        { return SaleUnits.unit(saleUnit); }
    public void setSaleUnit(String u)  { this.saleUnit = SaleUnits.unit(u); }
}
