package com.medstore.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class HospitalInvoice {
    private long          id;
    private String        invoiceNumber;
    private LocalDate     invoiceDate;
    private String        refNumber;
    private long          customerId;
    private String        customerName;
    private String        customerAddress;
    private BigDecimal    subTotal;
    private BigDecimal    discountRate;
    private BigDecimal    discountAmount;
    private BigDecimal    taxRate;
    private BigDecimal    taxAmount;
    private BigDecimal    totalAmount;
    private BigDecimal    amountPaid;
    private String        status;   // DELIVERED, SUBMITTED, UNDER_INSPECTION, APPROVED, PARTIAL, PAID, DISPUTED, CANCELLED (old: ISSUED, DRAFT)
    private String        notes;
    private String        branchCode;
    private String        createdBy;
    private LocalDateTime createdAt;
    private List<HospitalInvoiceItem> items = new ArrayList<>();

    // ── Getters / Setters ──────────────────────────────────────────────────────

    public long       getId()                              { return id; }
    public void       setId(long v)                        { this.id = v; }

    public String     getInvoiceNumber()                   { return invoiceNumber; }
    public void       setInvoiceNumber(String v)           { this.invoiceNumber = v; }

    public LocalDate  getInvoiceDate()                     { return invoiceDate; }
    public void       setInvoiceDate(LocalDate v)          { this.invoiceDate = v; }

    public String     getRefNumber()                       { return refNumber; }
    public void       setRefNumber(String v)               { this.refNumber = v; }

    public long       getCustomerId()                      { return customerId; }
    public void       setCustomerId(long v)                { this.customerId = v; }

    public String     getCustomerName()                    { return customerName; }
    public void       setCustomerName(String v)            { this.customerName = v; }

    public String     getCustomerAddress()                 { return customerAddress; }
    public void       setCustomerAddress(String v)         { this.customerAddress = v; }

    public BigDecimal getSubTotal()                        { return subTotal; }
    public void       setSubTotal(BigDecimal v)            { this.subTotal = v; }

    public BigDecimal getDiscountRate()                    { return discountRate; }
    public void       setDiscountRate(BigDecimal v)        { this.discountRate = v; }

    public BigDecimal getDiscountAmount()                  { return discountAmount; }
    public void       setDiscountAmount(BigDecimal v)      { this.discountAmount = v; }

    public BigDecimal getTaxRate()                         { return taxRate; }
    public void       setTaxRate(BigDecimal v)             { this.taxRate = v; }

    public BigDecimal getTaxAmount()                       { return taxAmount; }
    public void       setTaxAmount(BigDecimal v)           { this.taxAmount = v; }

    public BigDecimal getTotalAmount()                     { return totalAmount; }
    public void       setTotalAmount(BigDecimal v)         { this.totalAmount = v; }

    public BigDecimal getAmountPaid()                      { return amountPaid; }
    public void       setAmountPaid(BigDecimal v)          { this.amountPaid = v; }

    public String     getStatus()                          { return status; }
    public void       setStatus(String v)                  { this.status = v; }

    public String     getNotes()                           { return notes; }
    public void       setNotes(String v)                   { this.notes = v; }

    public String     getBranchCode()                      { return branchCode; }
    public void       setBranchCode(String v)              { this.branchCode = v; }

    public String     getCreatedBy()                       { return createdBy; }
    public void       setCreatedBy(String v)               { this.createdBy = v; }

    public LocalDateTime getCreatedAt()                    { return createdAt; }
    public void       setCreatedAt(LocalDateTime v)        { this.createdAt = v; }

    public List<HospitalInvoiceItem> getItems()            { return items; }
    public void       setItems(List<HospitalInvoiceItem> v){ this.items = v; }


    // ── Hospital supply stages and deductions ────────────────────────────────
    /** Workflow stages, in order. Payment status (PARTIAL / PAID / DISPUTED) is worked out from the money. */
    public static final String[] STAGES = {"DELIVERED", "SUBMITTED", "UNDER_INSPECTION", "APPROVED"};

    private String     stage = "DELIVERED";
    private String     challanNo;
    private String     grnNo;
    private LocalDate  submittedOn;
    private LocalDate  dueDate;
    private BigDecimal deducted = BigDecimal.ZERO;        // tax withheld + penalties (cleared)
    private BigDecimal writtenOff = BigDecimal.ZERO;
    private BigDecimal disputedAmount = BigDecimal.ZERO;
    private String     disputeReason;

    public String getStage() { return stage; }
    public void setStage(String v) { stage = v; }
    public String getChallanNo() { return challanNo; }
    public void setChallanNo(String v) { challanNo = v; }
    public String getGrnNo() { return grnNo; }
    public void setGrnNo(String v) { grnNo = v; }

    /**
     * Item columns that can each be left off the printed bill (walk-in customers usually do not need them).
     * Kept as the hidden ones, comma separated (e.g. "BATCH_NO,MFG_DATE"); empty = every column is printed.
     */
    public static final String PAK_SIZE = "PAK_SIZE", MFG_COMP = "MFG_COMP", BATCH_NO = "BATCH_NO",
                               MFG_DATE = "MFG_DATE", EXP_DATE = "EXP_DATE";
    public static final java.util.List<String> OPTIONAL_COLUMNS = java.util.List.of(PAK_SIZE, MFG_COMP, BATCH_NO, MFG_DATE, EXP_DATE);

    /** Our NTN as printed on this bill. null (older invoices) = the one in Settings; empty = left off. */
    private String storeNtn;
    public String getStoreNtn() { return storeNtn; }
    public void setStoreNtn(String v) { storeNtn = v == null ? null : v.trim(); }

    /** The hospital's NTN as printed on this bill (from Hospital Customers); empty = left off. */
    private String customerNtn;
    public String getCustomerNtn() { return customerNtn; }
    public void setCustomerNtn(String v) { customerNtn = v == null ? null : v.trim(); }

    private String hiddenColumns;
    public String getHiddenColumns() { return hiddenColumns; }
    public void setHiddenColumns(String v) { hiddenColumns = v == null || v.isBlank() ? null : v; }

    /** true if this column is printed on the bill. */
    public boolean shows(String column) {
        if (hiddenColumns == null) return true;
        for (String c : hiddenColumns.split(",")) if (c.trim().equalsIgnoreCase(column)) return false;
        return true;
    }

    /** Prints or hides one column. */
    public void setShown(String column, boolean shown) {
        java.util.List<String> hidden = new java.util.ArrayList<>();
        for (String c : OPTIONAL_COLUMNS) if (!c.equals(column) && !shows(c)) hidden.add(c);
        if (!shown) hidden.add(column);
        hidden.sort(java.util.Comparator.comparingInt(OPTIONAL_COLUMNS::indexOf));
        setHiddenColumns(String.join(",", hidden));
    }
    public LocalDate getSubmittedOn() { return submittedOn; }
    public void setSubmittedOn(LocalDate v) { submittedOn = v; }
    public LocalDate getDueDate() { return dueDate; }
    public void setDueDate(LocalDate v) { dueDate = v; }
    public BigDecimal getDeducted() { return deducted != null ? deducted : BigDecimal.ZERO; }
    public void setDeducted(BigDecimal v) { deducted = v; }
    public BigDecimal getWrittenOff() { return writtenOff != null ? writtenOff : BigDecimal.ZERO; }
    public void setWrittenOff(BigDecimal v) { writtenOff = v; }
    public BigDecimal getDisputedAmount() { return disputedAmount != null ? disputedAmount : BigDecimal.ZERO; }
    public void setDisputedAmount(BigDecimal v) { disputedAmount = v; }
    public String getDisputeReason() { return disputeReason; }
    public void setDisputeReason(String v) { disputeReason = v; }

    private BigDecimal pendingAllocated = BigDecimal.ZERO; // allocated from cheques not yet cleared (read only)
    public BigDecimal getPendingAllocated() { return pendingAllocated != null ? pendingAllocated : BigDecimal.ZERO; }
    public void setPendingAllocated(BigDecimal v) { pendingAllocated = v; }
    /** What can still be allocated: outstanding minus what uncleared cheques already cover. */
    public BigDecimal getOpenForAllocation() { return getBalance().subtract(getPendingAllocated()).max(BigDecimal.ZERO); }

    /** Cash received + deductions + write-offs (what closes the invoice). */
    public BigDecimal getSettled() {
        BigDecimal paid = amountPaid != null ? amountPaid : BigDecimal.ZERO;
        return paid.add(getDeducted()).add(getWrittenOff());
    }
    // ── Computed ──────────────────────────────────────────────────────────────

    public BigDecimal getBalance() {
        BigDecimal total = totalAmount != null ? totalAmount : BigDecimal.ZERO;
        BigDecimal paid  = amountPaid  != null ? amountPaid  : BigDecimal.ZERO;
        return total.subtract(paid).subtract(getDeducted()).subtract(getWrittenOff()).max(BigDecimal.ZERO);
    }

    public void recalcTotals() {
        subTotal = items.stream()
            .map(HospitalInvoiceItem::calcAmount)
            .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal discRate = discountRate != null ? discountRate : BigDecimal.ZERO;
        discountAmount = subTotal.multiply(discRate)
            .divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);

        BigDecimal afterDisc = subTotal.subtract(discountAmount);

        BigDecimal tRate = taxRate != null ? taxRate : BigDecimal.ZERO;
        taxAmount = afterDisc.multiply(tRate)
            .divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);

        totalAmount = afterDisc.add(taxAmount).setScale(2, RoundingMode.HALF_UP);
    }
}
