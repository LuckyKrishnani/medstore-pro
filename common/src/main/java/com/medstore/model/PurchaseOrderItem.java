package com.medstore.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

public class PurchaseOrderItem {

    private long       id;
    private long       orderId;
    private long       medicineId;
    private String     medicineName;
    private BigDecimal currentStock;
    private BigDecimal minimumStock;
    private BigDecimal orderQty;
    private BigDecimal purchasePrice;
    private BigDecimal totalAmount;

    // ── Getters / Setters ──────────────────────────────────────────────────────

    public long       getId()                         { return id; }
    public void       setId(long id)                  { this.id = id; }

    public long       getOrderId()                    { return orderId; }
    public void       setOrderId(long v)              { this.orderId = v; }

    public long       getMedicineId()                 { return medicineId; }
    public void       setMedicineId(long v)           { this.medicineId = v; }

    public String     getMedicineName()               { return medicineName; }
    public void       setMedicineName(String v)       { this.medicineName = v; }

    public BigDecimal getCurrentStock()               { return currentStock; }
    public void       setCurrentStock(BigDecimal v)   { this.currentStock = v; }

    public BigDecimal getMinimumStock()               { return minimumStock; }
    public void       setMinimumStock(BigDecimal v)   { this.minimumStock = v; }

    public BigDecimal getOrderQty()                   { return orderQty; }
    public void       setOrderQty(BigDecimal v)       { this.orderQty = v; recalc(); }

    public BigDecimal getPurchasePrice()              { return purchasePrice; }
    public void       setPurchasePrice(BigDecimal v)  { this.purchasePrice = v; recalc(); }

    public BigDecimal getTotalAmount()                { return totalAmount; }
    public void       setTotalAmount(BigDecimal v)    { this.totalAmount = v; }

    /** Shortfall = minimumStock * 2 - currentStock (how much to bring stock to 2× minimum). */
    public BigDecimal getShortfall() {
        BigDecimal cur = currentStock != null ? currentStock : BigDecimal.ZERO;
        BigDecimal min = minimumStock  != null ? minimumStock  : BigDecimal.ZERO;
        return min.multiply(new BigDecimal("2")).subtract(cur).max(BigDecimal.ZERO);
    }

    public BigDecimal getLineTotal() {
        if (orderQty == null || purchasePrice == null) return BigDecimal.ZERO;
        return orderQty.multiply(purchasePrice).setScale(2, RoundingMode.HALF_UP);
    }

    private void recalc() {
        totalAmount = getLineTotal();
    }
}
