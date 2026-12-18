package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * A bill as the return screen sees it: checked by the server (exists, this branch,
 * not cancelled, inside the return period) with what can still be returned per line.
 */
public class ReturnableBill {

    /** One bill line: what was sold, what is already back, what the customer paid. */
    public static class Line {
        private long billItemId;
        private long medicineId;
        private String medicineName;
        private String saleUnit = SaleUnits.PACK;
        private BigDecimal soldQty = BigDecimal.ZERO;
        private BigDecimal returnedQty = BigDecimal.ZERO;
        /** What the customer paid for the whole line, after discounts and the bill's rounding. */
        private BigDecimal paidTotal = BigDecimal.ZERO;
        private String batchNumber;
        /** Batches the line was sold from; more than one = the cashier picks the one on the pack. */
        private List<MedicineBatch> batches = new ArrayList<>();

        public long getBillItemId() { return billItemId; }
        public void setBillItemId(long v) { this.billItemId = v; }
        public long getMedicineId() { return medicineId; }
        public void setMedicineId(long v) { this.medicineId = v; }
        public String getMedicineName() { return medicineName; }
        public void setMedicineName(String v) { this.medicineName = v; }
        public String getSaleUnit() { return SaleUnits.unit(saleUnit); }
        public void setSaleUnit(String v) { this.saleUnit = SaleUnits.unit(v); }
        public BigDecimal getSoldQty() { return soldQty; }
        public void setSoldQty(BigDecimal v) { this.soldQty = v; }
        public BigDecimal getReturnedQty() { return returnedQty; }
        public void setReturnedQty(BigDecimal v) { this.returnedQty = v; }
        public BigDecimal getPaidTotal() { return paidTotal; }
        public void setPaidTotal(BigDecimal v) { this.paidTotal = v; }
        public String getBatchNumber() { return batchNumber; }
        public void setBatchNumber(String v) { this.batchNumber = v; }
        public List<MedicineBatch> getBatches() { return batches; }
        public void setBatches(List<MedicineBatch> v) { this.batches = v == null ? new ArrayList<>() : v; }

        /** Whole units that can still come back. */
        public BigDecimal getReturnable() {
            BigDecimal r = (soldQty == null ? BigDecimal.ZERO : soldQty).subtract(returnedQty == null ? BigDecimal.ZERO : returnedQty);
            return r.signum() < 0 ? BigDecimal.ZERO : r;
        }

        /** Paid per unit (for showing; the server works the exact refund out itself). */
        public BigDecimal getPaidPerUnit() {
            if (soldQty == null || soldQty.signum() <= 0 || paidTotal == null) return BigDecimal.ZERO;
            return paidTotal.divide(soldQty, 2, java.math.RoundingMode.HALF_UP);
        }
    }

    private long billId;
    private String invoiceNumber;
    private LocalDateTime billDate;
    private long customerId;
    private String customerName;
    private String paymentMethod;
    /** Days since the bill date (day 0 = the bill date). */
    private long daysOld;
    /** The store's return period (setting return.days). */
    private int returnDays;
    private List<Line> lines = new ArrayList<>();

    public long getBillId() { return billId; }
    public void setBillId(long v) { this.billId = v; }
    public String getInvoiceNumber() { return invoiceNumber; }
    public void setInvoiceNumber(String v) { this.invoiceNumber = v; }
    public LocalDateTime getBillDate() { return billDate; }
    public void setBillDate(LocalDateTime v) { this.billDate = v; }
    public long getCustomerId() { return customerId; }
    public void setCustomerId(long v) { this.customerId = v; }
    public String getCustomerName() { return customerName; }
    public void setCustomerName(String v) { this.customerName = v; }
    public String getPaymentMethod() { return paymentMethod; }
    public void setPaymentMethod(String v) { this.paymentMethod = v; }
    public long getDaysOld() { return daysOld; }
    public void setDaysOld(long v) { this.daysOld = v; }
    public int getReturnDays() { return returnDays; }
    public void setReturnDays(int v) { this.returnDays = v; }
    public List<Line> getLines() { return lines; }
    public void setLines(List<Line> v) { this.lines = v == null ? new ArrayList<>() : v; }
}
