package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public class Bill {
    private long          id;
    private String        invoiceNumber;
    private int           billYearMonth;    // YYYYMM for partition
    private LocalDateTime billDate;
    private Long          customerId;
    private String        customerName;
    private Long          salesmanId;
    private String        salesmanUserId;
    private String        branchCode;
    private BigDecimal    subtotal;
    private BigDecimal    discountAmount;
    private BigDecimal    taxAmount;
    private BigDecimal    totalAmount;
    private BigDecimal    amountPaid;
    private BigDecimal    changeAmount;
    private String        paymentMethod;
    private String        status;
    private String        notes;
    private LocalDateTime createdAt;

    private List<BillItem> items = new ArrayList<>();

    // ── helpers ───────────────────────────────────────────────────────────────

    public String getFormattedDate() {
        return billDate == null ? "" :
            billDate.format(DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm"));
    }

    // ── getters / setters ─────────────────────────────────────────────────────

    public long          getId()              { return id; }
    public void          setId(long id)       { this.id = id; }

    public String        getInvoiceNumber()   { return invoiceNumber; }
    public void          setInvoiceNumber(String i){ this.invoiceNumber = i; }

    public int           getBillYearMonth()   { return billYearMonth; }
    public void          setBillYearMonth(int y){ this.billYearMonth = y; }

    public LocalDateTime getBillDate()        { return billDate; }
    public void          setBillDate(LocalDateTime d){ this.billDate = d; }

    public Long          getCustomerId()      { return customerId; }
    public void          setCustomerId(Long c){ this.customerId = c; }

    public String        getCustomerName()    { return customerName; }
    public void          setCustomerName(String c){ this.customerName = c; }

    public Long          getSalesmanId()      { return salesmanId; }
    public void          setSalesmanId(Long s){ this.salesmanId = s; }

    public String        getSalesmanUserId()  { return salesmanUserId; }
    public void          setSalesmanUserId(String s){ this.salesmanUserId = s; }

    public String        getBranchCode()      { return branchCode; }
    public void          setBranchCode(String b){ this.branchCode = b; }

    public BigDecimal    getSubtotal()        { return subtotal; }
    public void          setSubtotal(BigDecimal s){ this.subtotal = s; }

    public BigDecimal    getDiscountAmount()  { return discountAmount; }
    public void          setDiscountAmount(BigDecimal d){ this.discountAmount = d; }

    public BigDecimal    getTaxAmount()       { return taxAmount; }
    public void          setTaxAmount(BigDecimal t){ this.taxAmount = t; }

    public BigDecimal    getTotalAmount()     { return totalAmount; }
    public void          setTotalAmount(BigDecimal t){ this.totalAmount = t; }

    public BigDecimal    getAmountPaid()      { return amountPaid; }
    public void          setAmountPaid(BigDecimal a){ this.amountPaid = a; }

    public BigDecimal    getChangeAmount()    { return changeAmount; }
    public void          setChangeAmount(BigDecimal c){ this.changeAmount = c; }

    public String        getPaymentMethod()   { return paymentMethod; }
    public void          setPaymentMethod(String p){ this.paymentMethod = p; }

    public String        getStatus()          { return status; }
    public void          setStatus(String s)  { this.status = s; }

    public String        getNotes()           { return notes; }
    public void          setNotes(String n)   { this.notes = n; }

    public LocalDateTime getCreatedAt()       { return createdAt; }
    public void          setCreatedAt(LocalDateTime c){ this.createdAt = c; }

    public List<BillItem> getItems()          { return items; }
    public void           setItems(List<BillItem> i){ this.items = i; }
    public void           addItem(BillItem item){ this.items.add(item); }
}
