package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class HospitalCustomer {
    private long          id;
    private String        name;
    private String        contactPerson;
    private String        address;
    private String        city;
    private String        phone;
    private String        email;
    private String        ntn;
    private int           creditDays;
    private BigDecimal    creditLimit;
    private BigDecimal    currentBalance;
    private boolean       active;
    private String        notes;
    private LocalDateTime createdAt;

    public long       getId()                       { return id; }
    public void       setId(long id)                { this.id = id; }

    public String     getName()                     { return name; }
    public void       setName(String v)             { this.name = v; }

    public String     getContactPerson()            { return contactPerson; }
    public void       setContactPerson(String v)    { this.contactPerson = v; }

    public String     getAddress()                  { return address; }
    public void       setAddress(String v)          { this.address = v; }

    public String     getCity()                     { return city; }
    public void       setCity(String v)             { this.city = v; }

    public String     getPhone()                    { return phone; }
    public void       setPhone(String v)            { this.phone = v; }

    public String     getEmail()                    { return email; }
    public void       setEmail(String v)            { this.email = v; }

    public String     getNtn()                      { return ntn; }
    public void       setNtn(String v)              { this.ntn = v; }

    public int        getCreditDays()               { return creditDays; }
    public void       setCreditDays(int v)          { this.creditDays = v; }

    public BigDecimal getCreditLimit()              { return creditLimit; }
    public void       setCreditLimit(BigDecimal v)  { this.creditLimit = v; }

    public BigDecimal getCurrentBalance()           { return currentBalance; }
    public void       setCurrentBalance(BigDecimal v){ this.currentBalance = v; }

    public boolean    isActive()                    { return active; }
    public void       setActive(boolean v)          { this.active = v; }

    public String     getNotes()                    { return notes; }
    public void       setNotes(String v)            { this.notes = v; }

    public LocalDateTime getCreatedAt()             { return createdAt; }
    public void       setCreatedAt(LocalDateTime v) { this.createdAt = v; }


    // ── Hospital supply payments ─────────────────────────────────────────────
    private String     hospitalType = "PRIVATE";    // GOVERNMENT or PRIVATE
    private BigDecimal whtRate;                     // income tax it withholds, %; null = store default
    private BigDecimal salesWhtRate = BigDecimal.ZERO;
    private BigDecimal onAccount = BigDecimal.ZERO; // cleared money not yet allocated
    private java.time.LocalDate lastBounceDate;

    public String getHospitalType() { return hospitalType; }
    public void setHospitalType(String v) { hospitalType = v; }
    public BigDecimal getWhtRate() { return whtRate; }
    public void setWhtRate(BigDecimal v) { whtRate = v; }
    public BigDecimal getSalesWhtRate() { return salesWhtRate != null ? salesWhtRate : BigDecimal.ZERO; }
    public void setSalesWhtRate(BigDecimal v) { salesWhtRate = v; }
    public BigDecimal getOnAccount() { return onAccount != null ? onAccount : BigDecimal.ZERO; }
    public void setOnAccount(BigDecimal v) { onAccount = v; }
    public java.time.LocalDate getLastBounceDate() { return lastBounceDate; }
    public void setLastBounceDate(java.time.LocalDate v) { lastBounceDate = v; }
    @Override
    public String toString() { return name != null ? name : ""; }

    /** Branch that owns this customer (Udhar / hospital accounts are per branch). */
    private String branchCode;
    public String getBranchCode()          { return branchCode; }
    public void   setBranchCode(String b)  { this.branchCode = b; }

    /** Minimum shelf life (days) this hospital accepts on supplied stock; 0 = no rule. */
    private int minExpiryDays;
    public int  getMinExpiryDays()         { return minExpiryDays; }
    public void setMinExpiryDays(int d)    { this.minExpiryDays = Math.max(0, d); }
}
