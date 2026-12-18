package com.medstore.service;

import com.medstore.model.BillItem;
import com.medstore.stock.BatchAllocator.Allocation;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Per-batch selling price, line splitting and the MRP limit (no DB). */
class BatchPricingTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 16);

    private static BillItem line(int qty, String price, boolean manual) {
        BillItem i = new BillItem();
        i.setMedicineId(7);
        i.setMedicineName("Test Tab 10s");
        i.setQuantity(BigDecimal.valueOf(qty));
        i.setUnitPrice(new BigDecimal(price));
        i.setDiscountPercent(BigDecimal.ZERO);
        i.setTaxPercent(BigDecimal.ZERO);
        i.setManualPrice(manual);
        return i;
    }

    private static BillingService.Portion part(long id, String no, LocalDate exp, int qty, String price) {
        return new BillingService.Portion(id, no, exp, BigDecimal.valueOf(qty), BigDecimal.valueOf(qty), new BigDecimal(price));
    }

    @Test
    @DisplayName("BT-05 each batch is charged its own price (B2 100, C3 120)")
    void batchPriceUsed() {
        BillItem i = line(1, "999", false);
        assertEquals(0, BillingService.batchPrice(i, new BigDecimal("100"), null).compareTo(new BigDecimal("100")));
        assertEquals(0, BillingService.batchPrice(i, new BigDecimal("120"), null).compareTo(new BigDecimal("120")));
    }

    @Test
    @DisplayName("BT-06 a line over B2 (100) and C3 (120) becomes two lines: 10 x 100 + 5 x 120 = 1600")
    void splitPerPrice() {
        BillItem i = line(15, "100", false);
        Map<BillItem, List<BillingService.Portion>> out = BillingService.priceLines(i, List.of(
                part(2, "B2", TODAY.plusDays(20), 10, "100"),
                part(3, "C3", TODAY.plusMonths(18), 5, "120")));
        assertEquals(2, out.size());
        BigDecimal total = BigDecimal.ZERO;
        for (BillItem l : out.keySet()) {
            total = total.add(l.getLineTotal());
            assertNotNull(l.getBatchId());
            assertNotNull(l.getExpiryDate());
        }
        assertEquals(0, total.compareTo(new BigDecimal("1600")));
        BillItem first = out.keySet().iterator().next();
        assertEquals("B2", first.getBatchNumber());
        assertEquals(0, first.getQuantity().compareTo(BigDecimal.TEN));
    }

    @Test
    @DisplayName("Batches with the same price stay one line, listing both batches")
    void samePriceOneLine() {
        Map<BillItem, List<BillingService.Portion>> out = BillingService.priceLines(line(15, "100", false), List.of(
                part(2, "B2", TODAY.plusDays(20), 10, "100"),
                part(3, "C3", TODAY.plusMonths(18), 5, "100.00")));
        assertEquals(1, out.size());
        BillItem l = out.keySet().iterator().next();
        assertEquals("B2+C3", l.getBatchNumber());
        assertNull(l.getBatchId());
        assertEquals(TODAY.plusDays(20), l.getExpiryDate());
        assertEquals(2, out.get(l).size());
    }

    @Test
    @DisplayName("BT-07 selling above the batch MRP is blocked (120 > MRP 110), at MRP is allowed")
    void mrpBlocks() {
        BillItem i = line(1, "120", true);
        assertTrue(BillingService.aboveMrp(i, new BigDecimal("120"), new BigDecimal("110")));
        assertFalse(BillingService.aboveMrp(i, new BigDecimal("110"), new BigDecimal("110")));
        assertFalse(BillingService.aboveMrp(i, new BigDecimal("500"), BigDecimal.ZERO));   // no MRP recorded
        // SP-05: a strip is checked against pack MRP / strips per pack (520 / 10 = 52)
        BillItem strip = line(5, "52", true);
        strip.setSaleUnit("STRIP");
        strip.setPackSize(10);
        assertFalse(BillingService.aboveMrp(strip, new BigDecimal("52"), new BigDecimal("520")));
        assertTrue(BillingService.aboveMrp(strip, new BigDecimal("53"), new BigDecimal("520")));
    }

    @Test
    @DisplayName("A typed (manual) price is kept instead of the batch price")
    void manualPriceKept() {
        BillItem i = line(1, "95", true);
        assertEquals(0, BillingService.batchPrice(i, new BigDecimal("100"), null).compareTo(new BigDecimal("95")));
    }

    @Test
    @DisplayName("A strip line split over batches keeps whole strips and adds up exactly")
    void stripSplit() {
        BillItem i = line(15, "50", false);
        i.setSaleUnit("STRIP");
        i.setPackSize(10);
        List<BigDecimal> q = BillingService.splitQuantity(i, List.of(
                new Allocation(2, "B2", TODAY, new BigDecimal("0.7000")),
                new Allocation(3, "C3", TODAY, new BigDecimal("0.8000"))));
        assertEquals(0, q.get(0).compareTo(BigDecimal.valueOf(7)));
        assertEquals(0, q.get(1).compareTo(BigDecimal.valueOf(8)));
    }
}
