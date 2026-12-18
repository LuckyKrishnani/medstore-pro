package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Part of a receipt given to one invoice, with what the hospital deducted from it.
 * A row without a receipt is a write-off (or an amount carried over from the old payment table).
 * The invoice is settled by {@link #settles()} = cash + tax withheld + penalty + written off,
 * but only once the receipt has cleared.
 */
public class HospitalAllocation {
    private long          id;
    private Long          receiptId;
    private String        receiptNo;      // JOIN convenience
    private String        chequeNo;       // JOIN convenience
    private String        receiptStatus;  // JOIN convenience
    private long          invoiceId;
    private String        invoiceNumber;  // JOIN convenience
    private String        customerName;   // JOIN convenience (reports)
    private java.time.LocalDate receiptDate; // JOIN convenience: cleared / received date
    public String getCustomerName() { return customerName; }
    public void setCustomerName(String v) { customerName = v; }
    public java.time.LocalDate getReceiptDate() { return receiptDate; }
    public void setReceiptDate(java.time.LocalDate v) { receiptDate = v; }
    private BigDecimal    amount     = BigDecimal.ZERO;
    private BigDecimal    whtIncome  = BigDecimal.ZERO;
    private BigDecimal    whtSales   = BigDecimal.ZERO;
    private BigDecimal    penalty    = BigDecimal.ZERO;
    private BigDecimal    writtenOff = BigDecimal.ZERO;
    private String        taxCertificate;
    private String        note;
    private String        allocatedBy;
    private LocalDateTime allocatedAt;

    public HospitalAllocation() {}

    public HospitalAllocation(long invoiceId, BigDecimal amount) {
        this.invoiceId = invoiceId;
        this.amount = amount;
    }

    private static BigDecimal z(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    /** How much of the invoice this row closes. */
    public BigDecimal settles() {
        return z(amount).add(z(whtIncome)).add(z(whtSales)).add(z(penalty)).add(z(writtenOff));
    }

    /** Tax withheld + penalty (not cash). */
    public BigDecimal deductions() { return z(whtIncome).add(z(whtSales)).add(z(penalty)); }

    public long getId() { return id; }
    public void setId(long v) { id = v; }
    public Long getReceiptId() { return receiptId; }
    public void setReceiptId(Long v) { receiptId = v; }
    public String getReceiptNo() { return receiptNo; }
    public void setReceiptNo(String v) { receiptNo = v; }
    public String getChequeNo() { return chequeNo; }
    public void setChequeNo(String v) { chequeNo = v; }
    public String getReceiptStatus() { return receiptStatus; }
    public void setReceiptStatus(String v) { receiptStatus = v; }
    public long getInvoiceId() { return invoiceId; }
    public void setInvoiceId(long v) { invoiceId = v; }
    public String getInvoiceNumber() { return invoiceNumber; }
    public void setInvoiceNumber(String v) { invoiceNumber = v; }
    public BigDecimal getAmount() { return z(amount); }
    public void setAmount(BigDecimal v) { amount = v; }
    public BigDecimal getWhtIncome() { return z(whtIncome); }
    public void setWhtIncome(BigDecimal v) { whtIncome = v; }
    public BigDecimal getWhtSales() { return z(whtSales); }
    public void setWhtSales(BigDecimal v) { whtSales = v; }
    public BigDecimal getPenalty() { return z(penalty); }
    public void setPenalty(BigDecimal v) { penalty = v; }
    public BigDecimal getWrittenOff() { return z(writtenOff); }
    public void setWrittenOff(BigDecimal v) { writtenOff = v; }
    public String getTaxCertificate() { return taxCertificate; }
    public void setTaxCertificate(String v) { taxCertificate = v; }
    public String getNote() { return note; }
    public void setNote(String v) { note = v; }
    public String getAllocatedBy() { return allocatedBy; }
    public void setAllocatedBy(String v) { allocatedBy = v; }
    public LocalDateTime getAllocatedAt() { return allocatedAt; }
    public void setAllocatedAt(LocalDateTime v) { allocatedAt = v; }
}
