package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class UdharPayment {

    private long          id;
    private long          customerId;
    private String        customerName;   // denormalized for display
    private BigDecimal    amount;
    private String        paymentMode;    // CASH, CARD, UPI, CHEQUE
    private String        notes;
    private String        receivedBy;
    private LocalDateTime receivedAt;

    // ── getters / setters ──────────────────────────────────────────────────

    public long          getId()                        { return id; }
    public void          setId(long id)                 { this.id = id; }

    public long          getCustomerId()                { return customerId; }
    public void          setCustomerId(long c)          { this.customerId = c; }

    public String        getCustomerName()              { return customerName; }
    public void          setCustomerName(String n)      { this.customerName = n; }

    public BigDecimal    getAmount()                    { return amount; }
    public void          setAmount(BigDecimal a)        { this.amount = a; }

    public String        getPaymentMode()               { return paymentMode; }
    public void          setPaymentMode(String m)       { this.paymentMode = m; }

    public String        getNotes()                     { return notes; }
    public void          setNotes(String n)             { this.notes = n; }

    public String        getReceivedBy()                { return receivedBy; }
    public void          setReceivedBy(String r)        { this.receivedBy = r; }

    public LocalDateTime getReceivedAt()                { return receivedAt; }
    public void          setReceivedAt(LocalDateTime t) { this.receivedAt = t; }
}
