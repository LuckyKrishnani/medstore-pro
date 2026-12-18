package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public class HospitalPayment {
    private long          id;
    private String        paymentNo;
    private long          invoiceId;
    private String        invoiceNumber;  // JOIN convenience
    private long          customerId;
    private String        customerName;   // JOIN convenience
    private LocalDate     paymentDate;
    private BigDecimal    amount;
    private String        paymentMode;    // CASH, CHEQUE, BANK_TRANSFER, OTHER
    private String        reference;
    private String        notes;
    private String        createdBy;
    private LocalDateTime createdAt;

    public long       getId()                       { return id; }
    public void       setId(long v)                 { this.id = v; }

    public String     getPaymentNo()                { return paymentNo; }
    public void       setPaymentNo(String v)        { this.paymentNo = v; }

    public long       getInvoiceId()                { return invoiceId; }
    public void       setInvoiceId(long v)          { this.invoiceId = v; }

    public String     getInvoiceNumber()            { return invoiceNumber; }
    public void       setInvoiceNumber(String v)    { this.invoiceNumber = v; }

    public long       getCustomerId()               { return customerId; }
    public void       setCustomerId(long v)         { this.customerId = v; }

    public String     getCustomerName()             { return customerName; }
    public void       setCustomerName(String v)     { this.customerName = v; }

    public LocalDate  getPaymentDate()              { return paymentDate; }
    public void       setPaymentDate(LocalDate v)   { this.paymentDate = v; }

    public BigDecimal getAmount()                   { return amount; }
    public void       setAmount(BigDecimal v)       { this.amount = v; }

    public String     getPaymentMode()              { return paymentMode; }
    public void       setPaymentMode(String v)      { this.paymentMode = v; }

    public String     getReference()                { return reference; }
    public void       setReference(String v)        { this.reference = v; }

    public String     getNotes()                    { return notes; }
    public void       setNotes(String v)            { this.notes = v; }

    public String     getCreatedBy()                { return createdBy; }
    public void       setCreatedBy(String v)        { this.createdBy = v; }

    public LocalDateTime getCreatedAt()             { return createdAt; }
    public void       setCreatedAt(LocalDateTime v) { this.createdAt = v; }
}
