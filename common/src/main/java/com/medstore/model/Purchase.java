package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class Purchase {
    private long          id;
    private String        purchaseNumber;
    private LocalDateTime purchaseDate;
    private long          supplierId;
    private String        supplierName;
    private BigDecimal    subtotal;
    private BigDecimal    discountAmount;
    private BigDecimal    taxAmount;
    private BigDecimal    totalAmount;
    private BigDecimal    amountPaid;
    private String        paymentMethod;  // CASH, CREDIT, CHEQUE, BANK
    private String        status;         // RECEIVED, PARTIAL, CANCELLED
    private String        invoiceRef;     // supplier's own invoice number
    private String        notes;
    private String        branchCode;
    private String        createdBy;
    private LocalDateTime createdAt;

    private List<PurchaseItem> items = new ArrayList<>();

    // ── getters / setters ──────────────────────────────────────────────────

    public long          getId()                        { return id; }
    public void          setId(long id)                 { this.id = id; }

    public String        getPurchaseNumber()            { return purchaseNumber; }
    public void          setPurchaseNumber(String n)    { this.purchaseNumber = n; }

    public LocalDateTime getPurchaseDate()              { return purchaseDate; }
    public void          setPurchaseDate(LocalDateTime d){ this.purchaseDate = d; }

    public long          getSupplierId()                { return supplierId; }
    public void          setSupplierId(long s)          { this.supplierId = s; }

    public String        getSupplierName()              { return supplierName; }
    public void          setSupplierName(String s)      { this.supplierName = s; }

    public BigDecimal    getSubtotal()                  { return subtotal; }
    public void          setSubtotal(BigDecimal s)      { this.subtotal = s; }

    public BigDecimal    getDiscountAmount()            { return discountAmount; }
    public void          setDiscountAmount(BigDecimal d){ this.discountAmount = d; }

    public BigDecimal    getTaxAmount()                 { return taxAmount; }
    public void          setTaxAmount(BigDecimal t)     { this.taxAmount = t; }

    public BigDecimal    getTotalAmount()               { return totalAmount; }
    public void          setTotalAmount(BigDecimal t)   { this.totalAmount = t; }

    public BigDecimal    getAmountPaid()                { return amountPaid; }
    public void          setAmountPaid(BigDecimal a)    { this.amountPaid = a; }

    public String        getPaymentMethod()             { return paymentMethod; }
    public void          setPaymentMethod(String m)     { this.paymentMethod = m; }

    public String        getStatus()                    { return status; }
    public void          setStatus(String s)            { this.status = s; }

    public String        getInvoiceRef()                { return invoiceRef; }
    public void          setInvoiceRef(String r)        { this.invoiceRef = r; }

    public String        getNotes()                     { return notes; }
    public void          setNotes(String n)             { this.notes = n; }

    public String        getBranchCode()                { return branchCode; }
    public void          setBranchCode(String b)        { this.branchCode = b; }

    public String        getCreatedBy()                 { return createdBy; }
    public void          setCreatedBy(String u)         { this.createdBy = u; }

    public LocalDateTime getCreatedAt()                 { return createdAt; }
    public void          setCreatedAt(LocalDateTime t)  { this.createdAt = t; }

    public List<PurchaseItem> getItems()               { return items; }
    public void          setItems(List<PurchaseItem> i) { this.items = i; }

    public BigDecimal getBalance() {
        BigDecimal paid  = amountPaid    != null ? amountPaid    : BigDecimal.ZERO;
        BigDecimal total = totalAmount   != null ? totalAmount   : BigDecimal.ZERO;
        return total.subtract(paid);
    }
}
