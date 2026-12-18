package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class Supplier {
    private long          id;
    private String        supplierCode;
    private String        name;
    private String        contactPerson;
    private String        phone;
    private String        email;
    private String        address;
    private String        city;
    private String        companyName;      // the distributor's own registered company name (optional)
    private int           creditDays;
    private BigDecimal    creditLimit;
    private BigDecimal    currentBalance;  // positive = we owe supplier
    private boolean       active;
    private String        notes;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    // ── getters / setters ──────────────────────────────────────────────────

    public long          getId()                        { return id; }
    public void          setId(long id)                 { this.id = id; }

    public String        getSupplierCode()              { return supplierCode; }
    public void          setSupplierCode(String c)      { this.supplierCode = c; }

    public String        getName()                      { return name; }
    public void          setName(String n)              { this.name = n; }

    public String        getContactPerson()             { return contactPerson; }
    public void          setContactPerson(String cp)    { this.contactPerson = cp; }

    public String        getPhone()                     { return phone; }
    public void          setPhone(String p)             { this.phone = p; }

    public String        getEmail()                     { return email; }
    public void          setEmail(String e)             { this.email = e; }

    public String        getAddress()                   { return address; }
    public void          setAddress(String a)           { this.address = a; }

    public String        getCity()                      { return city; }
    public void          setCity(String c)              { this.city = c; }

    public String        getCompanyName()               { return companyName; }
    public void          setCompanyName(String c)       { this.companyName = c; }

    public int           getCreditDays()                { return creditDays; }
    public void          setCreditDays(int d)           { this.creditDays = d; }

    public BigDecimal    getCreditLimit()               { return creditLimit; }
    public void          setCreditLimit(BigDecimal l)   { this.creditLimit = l; }

    public BigDecimal    getCurrentBalance()            { return currentBalance; }
    public void          setCurrentBalance(BigDecimal b){ this.currentBalance = b; }

    public boolean       isActive()                     { return active; }
    public void          setActive(boolean a)           { this.active = a; }

    public String        getNotes()                     { return notes; }
    public void          setNotes(String n)             { this.notes = n; }

    public LocalDateTime getCreatedAt()                 { return createdAt; }
    public void          setCreatedAt(LocalDateTime t)  { this.createdAt = t; }

    public LocalDateTime getUpdatedAt()                 { return updatedAt; }
    public void          setUpdatedAt(LocalDateTime t)  { this.updatedAt = t; }

    @Override public String toString() {
        return name + (companyName != null && !companyName.isBlank() ? " (" + companyName + ")" : "");
    }
}
