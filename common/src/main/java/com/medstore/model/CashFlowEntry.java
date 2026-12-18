package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public class CashFlowEntry {
    private long          id;
    private LocalDateTime entryDate;
    private String        entryType;   // SALE, PURCHASE, EXPENSE, REFUND, ADJUSTMENT, OPENING_BALANCE
    private String        referenceNumber;
    private String        description;
    private BigDecimal    creditAmount;
    private BigDecimal    debitAmount;
    private BigDecimal    runningBalance;
    private String        branchCode;
    private String        userId;
    private LocalDateTime createdAt;

    public CashFlowEntry() {}

    public CashFlowEntry(String entryType, String referenceNumber,
                         String description, BigDecimal credit, BigDecimal debit,
                         String branchCode, String userId) {
        this.entryType       = entryType;
        this.referenceNumber = referenceNumber;
        this.description     = description;
        this.creditAmount    = credit;
        this.debitAmount     = debit;
        this.branchCode      = branchCode;
        this.userId          = userId;
        this.entryDate       = LocalDateTime.now();
    }

    // ── getters / setters ─────────────────────────────────────────────────────

    public long          getId()              { return id; }
    public void          setId(long id)       { this.id = id; }

    public LocalDateTime getEntryDate()       { return entryDate; }
    public void          setEntryDate(LocalDateTime d){ this.entryDate = d; }

    public String        getEntryType()       { return entryType; }
    public void          setEntryType(String t){ this.entryType = t; }

    public String        getReferenceNumber() { return referenceNumber; }
    public void          setReferenceNumber(String r){ this.referenceNumber = r; }

    public String        getDescription()     { return description; }
    public void          setDescription(String d){ this.description = d; }

    public BigDecimal    getCreditAmount()    { return creditAmount; }
    public void          setCreditAmount(BigDecimal c){ this.creditAmount = c; }

    public BigDecimal    getDebitAmount()     { return debitAmount; }
    public void          setDebitAmount(BigDecimal d){ this.debitAmount = d; }

    public BigDecimal    getRunningBalance()  { return runningBalance; }
    public void          setRunningBalance(BigDecimal r){ this.runningBalance = r; }

    public String        getBranchCode()      { return branchCode; }
    public void          setBranchCode(String b){ this.branchCode = b; }

    public String        getUserId()          { return userId; }
    public void          setUserId(String u)  { this.userId = u; }

    public LocalDateTime getCreatedAt()       { return createdAt; }
    public void          setCreatedAt(LocalDateTime c){ this.createdAt = c; }
}
