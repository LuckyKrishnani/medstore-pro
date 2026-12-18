package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class SaleReturn {
    private long          id;
    private String        returnNumber;
    private LocalDateTime returnDate;
    private String        originalInvoice;
    private long          customerId;
    private String        customerName;
    private BigDecimal    totalAmount;
    private String        refundMethod;   // CASH, CREDIT, EXCHANGE
    private String        reason;
    private String        status;         // COMPLETED, CANCELLED
    private String        branchCode;
    private String        createdBy;
    private LocalDateTime createdAt;

    private List<SaleReturnItem> items = new ArrayList<>();
    private long          billId;
    private LocalDateTime billDate;
    public long getBillId() { return billId; }
    public void setBillId(long v) { this.billId = v; }
    public LocalDateTime getBillDate() { return billDate; }
    public void setBillDate(LocalDateTime v) { this.billDate = v; }

    public long          getId()                         { return id; }
    public void          setId(long id)                  { this.id = id; }

    public String        getReturnNumber()               { return returnNumber; }
    public void          setReturnNumber(String n)       { this.returnNumber = n; }

    public LocalDateTime getReturnDate()                 { return returnDate; }
    public void          setReturnDate(LocalDateTime d)  { this.returnDate = d; }

    public String        getOriginalInvoice()            { return originalInvoice; }
    public void          setOriginalInvoice(String o)    { this.originalInvoice = o; }

    public long          getCustomerId()                 { return customerId; }
    public void          setCustomerId(long c)           { this.customerId = c; }

    public String        getCustomerName()               { return customerName; }
    public void          setCustomerName(String n)       { this.customerName = n; }

    public BigDecimal    getTotalAmount()                { return totalAmount; }
    public void          setTotalAmount(BigDecimal t)    { this.totalAmount = t; }

    public String        getRefundMethod()               { return refundMethod; }
    public void          setRefundMethod(String m)       { this.refundMethod = m; }

    public String        getReason()                     { return reason; }
    public void          setReason(String r)             { this.reason = r; }

    public String        getStatus()                     { return status; }
    public void          setStatus(String s)             { this.status = s; }

    public String        getBranchCode()                 { return branchCode; }
    public void          setBranchCode(String b)         { this.branchCode = b; }

    public String        getCreatedBy()                  { return createdBy; }
    public void          setCreatedBy(String u)          { this.createdBy = u; }

    public LocalDateTime getCreatedAt()                  { return createdAt; }
    public void          setCreatedAt(LocalDateTime t)   { this.createdAt = t; }

    public List<SaleReturnItem> getItems()               { return items; }
    public void          setItems(List<SaleReturnItem> i){ this.items = i; }
}
