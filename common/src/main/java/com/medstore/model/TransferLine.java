package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** A request to send a quantity of one medicine (in packs) to another branch. */
public class TransferLine {
    private long medicineId;
    private BigDecimal quantity;

    public long getMedicineId() { return medicineId; }
    public void setMedicineId(long v) { this.medicineId = v; }
    public BigDecimal getQuantity() { return quantity; }
    public void setQuantity(BigDecimal v) { this.quantity = v; }

    /** STRIP or PACK: what the quantity counts (whole numbers only). */
    private String saleUnit = SaleUnits.PACK;
    public String getSaleUnit() { return SaleUnits.unit(saleUnit); }
    public void setSaleUnit(String u) { this.saleUnit = SaleUnits.unit(u); }
}
