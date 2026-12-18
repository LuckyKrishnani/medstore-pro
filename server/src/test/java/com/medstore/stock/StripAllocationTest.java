package com.medstore.stock;

import com.medstore.model.SaleUnits;
import com.medstore.stock.BatchAllocator.Allocation;
import com.medstore.stock.BatchAllocator.Batch;
import com.medstore.stock.BatchAllocator.InsufficientStockException;
import com.medstore.stock.BatchAllocator.Mode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Whole strips / packs over batches (Test Tab: 10 strips per pack, 3 packs in stock). */
class StripAllocationTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 17);
    private static Batch b(long id, String packs, LocalDate exp) {
        return new Batch(id, "B" + id, exp, new BigDecimal(packs));
    }

    @Test @DisplayName("SP-01: 2 strips take 0.2 pack; 28 strips (2 packs + 8 strips) are left")
    void twoStrips() throws Exception {
        Batch batch = b(1, "3", TODAY.plusYears(1));
        List<Allocation> a = BatchAllocator.allocateUnits(List.of(batch), 2, 10, 1, TODAY, Mode.SALE);
        assertEquals(1, a.size());
        assertEquals(0, a.get(0).quantity().compareTo(new BigDecimal("0.2")));
        BigDecimal left = batch.quantity().subtract(a.get(0).quantity());
        assertEquals("2 packs + 8 strips", SaleUnits.describe(left, 10));
    }

    @Test @DisplayName("SP-02: 1 pack takes 10 strips")
    void onePack() throws Exception {
        List<Allocation> a = BatchAllocator.allocateUnits(List.of(b(1, "3", TODAY.plusYears(1))), 1, 10, 10, TODAY, Mode.SALE);
        assertEquals(0, a.get(0).quantity().compareTo(BigDecimal.ONE));
    }

    @Test @DisplayName("A pack comes from a batch holding a whole pack, never two part packs")
    void packNotSplitAcrossBatches() throws Exception {
        Batch opened = b(1, "0.3", TODAY.plusMonths(2));   // 3 loose strips, earliest expiry
        Batch full = b(2, "2", TODAY.plusYears(1));
        List<Allocation> a = BatchAllocator.allocateUnits(List.of(opened, full), 1, 10, 10, TODAY, Mode.SALE);
        assertEquals(1, a.size());
        assertEquals(2, a.get(0).batchId());
        // strips still come from the earliest batch first
        List<Allocation> s = BatchAllocator.allocateUnits(List.of(opened, full), 5, 10, 1, TODAY, Mode.SALE);
        assertEquals(1, s.get(0).batchId());
        assertEquals(0, s.get(0).quantity().compareTo(new BigDecimal("0.3")));
        assertEquals(0, s.get(1).quantity().compareTo(new BigDecimal("0.2")));
    }

    @Test @DisplayName("No whole pack left: a pack sale is refused (sell strips instead)")
    void noWholePack() {
        assertThrows(InsufficientStockException.class, () ->
                BatchAllocator.allocateUnits(List.of(b(1, "0.9", TODAY.plusYears(1))), 1, 10, 10, TODAY, Mode.SALE));
    }

    @Test @DisplayName("Expired batches are never sold by strip either")
    void expiredSkipped() {
        assertThrows(InsufficientStockException.class, () ->
                BatchAllocator.allocateUnits(List.of(b(1, "3", TODAY.minusDays(1))), 1, 10, 1, TODAY, Mode.SALE));
    }

    @Test @DisplayName("Thirds stay exact: three single strips empty a 3-strip pack")
    void thirdsStayOnGrid() throws Exception {
        BigDecimal q = BigDecimal.ONE;
        for (int i = 0; i < 3; i++) {
            List<Allocation> a = BatchAllocator.allocateUnits(List.of(b(1, q.toPlainString(), TODAY.plusYears(1))), 1, 3, 1, TODAY, Mode.SALE);
            q = q.subtract(a.get(0).quantity());
        }
        assertEquals(0, q.signum());
    }

    @Test @DisplayName("SP-07: a part strip from old loose sales is not sold and stays for the recount")
    void partStripStays() throws Exception {
        Batch old = b(1, "2.35", TODAY.plusYears(1));   // 23.5 strips
        List<Allocation> a = BatchAllocator.allocateUnits(List.of(old), 23, 10, 1, TODAY, Mode.SALE);
        BigDecimal left = old.quantity().subtract(a.get(0).quantity());
        assertEquals(0, left.compareTo(new BigDecimal("0.05")));
        assertThrows(InsufficientStockException.class, () ->
                BatchAllocator.allocateUnits(List.of(old), 24, 10, 1, TODAY, Mode.SALE));
    }
}
