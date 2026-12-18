package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Represents a credit customer (Udhar customer).
 * current_balance = total amount still owed by the customer (positive = they owe us).
 */
public class Customer {

    private long          id;
    private String        customerCode;
    private String        name;
    private String        phone;
    private String        email;
    private String        address;
    private BigDecimal    creditLimit;
    private BigDecimal    currentBalance;  // positive = customer owes us
    private boolean       active;
    private String        notes;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    // ── getters / setters ──────────────────────────────────────────────────

    public long          getId()                         { return id; }
    public void          setId(long id)                  { this.id = id; }

    public String        getCustomerCode()               { return customerCode; }
    public void          setCustomerCode(String c)       { this.customerCode = c; }

    public String        getName()                       { return name; }
    public void          setName(String n)               { this.name = n; }

    public String        getPhone()                      { return phone; }
    public void          setPhone(String p)              { this.phone = p; }

    public String        getEmail()                      { return email; }
    public void          setEmail(String e)              { this.email = e; }

    public String        getAddress()                    { return address; }
    public void          setAddress(String a)            { this.address = a; }

    public BigDecimal    getCreditLimit()                { return creditLimit; }
    public void          setCreditLimit(BigDecimal l)    { this.creditLimit = l; }

    public BigDecimal    getCurrentBalance()             { return currentBalance; }
    public void          setCurrentBalance(BigDecimal b) { this.currentBalance = b; }

    public boolean       isActive()                      { return active; }
    public void          setActive(boolean a)            { this.active = a; }

    public String        getNotes()                      { return notes; }
    public void          setNotes(String n)              { this.notes = n; }

    public LocalDateTime getCreatedAt()                  { return createdAt; }
    public void          setCreatedAt(LocalDateTime t)   { this.createdAt = t; }

    public LocalDateTime getUpdatedAt()                  { return updatedAt; }
    public void          setUpdatedAt(LocalDateTime t)   { this.updatedAt = t; }

    @Override
    public String toString() {
        return name + (phone != null && !phone.isBlank() ? " (" + phone + ")" : "");
    }

    /** Branch that owns this customer (Udhar / hospital accounts are per branch). */
    private String branchCode;
    public String getBranchCode()          { return branchCode; }
    public void   setBranchCode(String b)  { this.branchCode = b; }
}
