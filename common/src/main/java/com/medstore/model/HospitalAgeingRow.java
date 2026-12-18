package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDate;

/** What one hospital owes, split by how old each invoice is (see {@link HospitalLedgerMath#BUCKETS}). */
public class HospitalAgeingRow {
    private long         customerId;
    private String       customerName;
    private String       branchCode;
    private String       hospitalType;
    private int          creditDays;
    private BigDecimal[] buckets = {BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
    private BigDecimal   total = BigDecimal.ZERO;
    private BigDecimal   overdue = BigDecimal.ZERO;      // past the hospital's credit days / due date
    private BigDecimal   disputed = BigDecimal.ZERO;
    private BigDecimal   onAccount = BigDecimal.ZERO;    // cleared money not yet allocated
    private BigDecimal   pendingCheques = BigDecimal.ZERO;
    private int          oldestDays;
    private LocalDate    lastBounceDate;

    public void add(int bucket, BigDecimal amount) {
        buckets[bucket] = buckets[bucket].add(amount);
        total = total.add(amount);
    }

    public long getCustomerId() { return customerId; }
    public void setCustomerId(long v) { customerId = v; }
    public String getCustomerName() { return customerName; }
    public void setCustomerName(String v) { customerName = v; }
    public String getBranchCode() { return branchCode; }
    public void setBranchCode(String v) { branchCode = v; }
    public String getHospitalType() { return hospitalType; }
    public void setHospitalType(String v) { hospitalType = v; }
    public int getCreditDays() { return creditDays; }
    public void setCreditDays(int v) { creditDays = v; }
    public BigDecimal[] getBuckets() { return buckets; }
    public BigDecimal getBucket(int i) { return buckets[i]; }
    public BigDecimal getTotal() { return total; }
    public BigDecimal getOverdue() { return overdue; }
    public void setOverdue(BigDecimal v) { overdue = v; }
    public BigDecimal getDisputed() { return disputed; }
    public void setDisputed(BigDecimal v) { disputed = v; }
    public BigDecimal getOnAccount() { return onAccount; }
    public void setOnAccount(BigDecimal v) { onAccount = v; }
    public BigDecimal getPendingCheques() { return pendingCheques; }
    public void setPendingCheques(BigDecimal v) { pendingCheques = v; }
    public int getOldestDays() { return oldestDays; }
    public void setOldestDays(int v) { oldestDays = v; }
    public LocalDate getLastBounceDate() { return lastBounceDate; }
    public void setLastBounceDate(LocalDate v) { lastBounceDate = v; }
}
