package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** One cheque, transfer, pay order or cash amount received from a hospital (the cheque register). */
public class HospitalReceipt {

    /** Clearing status of a receipt; only {@link #CLEARED} money counts. */
    public enum Status {
        RECEIVED, DEPOSITED, CLEARED, BOUNCED, CANCELLED;

        /** Allowed status changes: Received → Deposited → Cleared, Deposited/Cleared → Bounced, Received → Cancelled. */
        public boolean canMoveTo(Status to) {
            return switch (this) {
                case RECEIVED  -> to == DEPOSITED || to == CANCELLED;
                case DEPOSITED -> to == CLEARED || to == BOUNCED;
                case CLEARED   -> to == BOUNCED;
                case BOUNCED, CANCELLED -> false;
            };
        }

        /** Allocations of a bounced or cancelled receipt no longer settle anything, not even pending. */
        public boolean isLive() { return this != BOUNCED && this != CANCELLED; }
    }

    /** Cash and bank transfers count as cleared when saved; cheques and pay orders must clear first. */
    public static boolean clearsOnSave(String mode) {
        return "CASH".equals(mode) || "BANK_TRANSFER".equals(mode) || "OTHER".equals(mode);
    }

    private long          id;
    private String        receiptNo;
    private long          customerId;
    private String        customerName;
    private String        branchCode;
    private String        mode;          // CASH, CHEQUE, BANK_TRANSFER, PAY_ORDER, OTHER
    private String        chequeNo;
    private String        bank;
    private LocalDate     chequeDate;
    private LocalDate     receivedDate;
    private LocalDate     depositDate;
    private LocalDate     clearedDate;
    private BigDecimal    amount = BigDecimal.ZERO;
    private BigDecimal    allocated = BigDecimal.ZERO;   // sum of allocation cash amounts (read only)
    private String        status = "RECEIVED";
    private String        returnMemo;
    private String        notes;
    private String        createdBy;
    private LocalDateTime createdAt;

    public long getId() { return id; }
    public void setId(long v) { id = v; }
    public String getReceiptNo() { return receiptNo; }
    public void setReceiptNo(String v) { receiptNo = v; }
    public long getCustomerId() { return customerId; }
    public void setCustomerId(long v) { customerId = v; }
    public String getCustomerName() { return customerName; }
    public void setCustomerName(String v) { customerName = v; }
    public String getBranchCode() { return branchCode; }
    public void setBranchCode(String v) { branchCode = v; }
    public String getMode() { return mode; }
    public void setMode(String v) { mode = v; }
    public String getChequeNo() { return chequeNo; }
    public void setChequeNo(String v) { chequeNo = v; }
    public String getBank() { return bank; }
    public void setBank(String v) { bank = v; }
    public LocalDate getChequeDate() { return chequeDate; }
    public void setChequeDate(LocalDate v) { chequeDate = v; }
    public LocalDate getReceivedDate() { return receivedDate; }
    public void setReceivedDate(LocalDate v) { receivedDate = v; }
    public LocalDate getDepositDate() { return depositDate; }
    public void setDepositDate(LocalDate v) { depositDate = v; }
    public LocalDate getClearedDate() { return clearedDate; }
    public void setClearedDate(LocalDate v) { clearedDate = v; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal v) { amount = v; }
    public BigDecimal getAllocated() { return allocated; }
    public void setAllocated(BigDecimal v) { allocated = v; }
    public String getStatus() { return status; }
    public void setStatus(String v) { status = v; }
    public String getReturnMemo() { return returnMemo; }
    public void setReturnMemo(String v) { returnMemo = v; }
    public String getNotes() { return notes; }
    public void setNotes(String v) { notes = v; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String v) { createdBy = v; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime v) { createdAt = v; }

    /** Part of the receipt not yet given to any invoice. */
    public BigDecimal getOnAccount() {
        BigDecimal a = amount == null ? BigDecimal.ZERO : amount;
        return a.subtract(allocated == null ? BigDecimal.ZERO : allocated);
    }

    /** A cheque dated after {@code today} (cannot be deposited / cleared yet). */
    public boolean isPostDated(LocalDate today) {
        return chequeDate != null && chequeDate.isAfter(today);
    }
}
