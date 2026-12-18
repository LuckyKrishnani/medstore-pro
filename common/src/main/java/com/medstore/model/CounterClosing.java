package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Represents a day-end counter closing record.
 * One record per cashier per day.
 */
public class CounterClosing {

    private long        id;
    private LocalDate   closingDate;
    private String      userId;
    private String      userFullName;
    private int         counterNumber;
    private String      branchCode;

    // Sales breakdown (auto-loaded from bills)
    private int         totalBills;
    private BigDecimal  totalSales      = BigDecimal.ZERO;
    private BigDecimal  totalDiscounts  = BigDecimal.ZERO;
    private BigDecimal  cashSales       = BigDecimal.ZERO;
    private BigDecimal  cardSales       = BigDecimal.ZERO;
    private BigDecimal  upiSales        = BigDecimal.ZERO;
    private BigDecimal  creditSales     = BigDecimal.ZERO;

    // Cash count (entered by cashier)
    private BigDecimal  openingBalance  = BigDecimal.ZERO;
    private BigDecimal  expectedCash    = BigDecimal.ZERO;  // openingBalance + cashSales
    private BigDecimal  actualCash      = BigDecimal.ZERO;
    private BigDecimal  cashDifference  = BigDecimal.ZERO;  // actualCash - expectedCash

    private String      notes;
    private LocalDateTime closedAt;
    private String      shiftType;   // "MORNING" or "NIGHT"

    // ── Getters / Setters ───────────────────────────────────────────────────────

    public long getId()                         { return id; }
    public void setId(long id)                  { this.id = id; }

    public LocalDate getClosingDate()           { return closingDate; }
    public void setClosingDate(LocalDate d)     { this.closingDate = d; }

    public String getUserId()                   { return userId; }
    public void setUserId(String u)             { this.userId = u; }

    public String getUserFullName()             { return userFullName; }
    public void setUserFullName(String n)       { this.userFullName = n; }

    public int getCounterNumber()               { return counterNumber; }
    public void setCounterNumber(int c)         { this.counterNumber = c; }

    public String getBranchCode()               { return branchCode; }
    public void setBranchCode(String b)         { this.branchCode = b; }

    public int getTotalBills()                  { return totalBills; }
    public void setTotalBills(int t)            { this.totalBills = t; }

    public BigDecimal getTotalSales()           { return totalSales; }
    public void setTotalSales(BigDecimal v)     { this.totalSales = v; }

    public BigDecimal getTotalDiscounts()       { return totalDiscounts; }
    public void setTotalDiscounts(BigDecimal v) { this.totalDiscounts = v; }

    public BigDecimal getCashSales()            { return cashSales; }
    public void setCashSales(BigDecimal v)      { this.cashSales = v; }

    public BigDecimal getCardSales()            { return cardSales; }
    public void setCardSales(BigDecimal v)      { this.cardSales = v; }

    public BigDecimal getUpiSales()             { return upiSales; }
    public void setUpiSales(BigDecimal v)       { this.upiSales = v; }

    public BigDecimal getCreditSales()          { return creditSales; }
    public void setCreditSales(BigDecimal v)    { this.creditSales = v; }

    public BigDecimal getOpeningBalance()       { return openingBalance; }
    public void setOpeningBalance(BigDecimal v) { this.openingBalance = v; }

    public BigDecimal getExpectedCash()         { return expectedCash; }
    public void setExpectedCash(BigDecimal v)   { this.expectedCash = v; }

    public BigDecimal getActualCash()           { return actualCash; }
    public void setActualCash(BigDecimal v)     { this.actualCash = v; }

    public BigDecimal getCashDifference()       { return cashDifference; }
    public void setCashDifference(BigDecimal v) { this.cashDifference = v; }

    public String getNotes()                    { return notes; }
    public void setNotes(String n)              { this.notes = n; }

    public LocalDateTime getClosedAt()          { return closedAt; }
    public void setClosedAt(LocalDateTime t)    { this.closedAt = t; }

    public String getShiftType()                { return shiftType; }
    public void setShiftType(String s)          { this.shiftType = s; }
}
