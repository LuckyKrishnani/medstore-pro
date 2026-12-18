package com.medstore.stock;

import com.medstore.stock.BatchAllocator.Allocation;
import com.medstore.stock.BatchAllocator.Batch;
import com.medstore.stock.BatchAllocator.InsufficientStockException;
import com.medstore.stock.BatchAllocator.Mode;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** FEFO allocation rules (no DB needed). */
class BatchAllocatorTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);

    private static Batch b(long id, String no, LocalDate exp, int qty) {
        return new Batch(id, no, exp, BigDecimal.valueOf(qty));
    }

    private static BigDecimal n(int v) { return BigDecimal.valueOf(v); }

    @Test
    void takesEarliestExpiryFirst() throws Exception {
        List<Batch> batches = List.of(
                b(1, "LATE", TODAY.plusMonths(12), 10),
                b(2, "SOON", TODAY.plusMonths(2), 10));
        List<Allocation> a = BatchAllocator.allocate(batches, n(4), TODAY, Mode.SALE);
        assertEquals(1, a.size());
        assertEquals(2, a.get(0).batchId());
        assertEquals(0, a.get(0).quantity().compareTo(n(4)));
    }

    @Test
    void splitsAcrossBatchesInFefoOrder() throws Exception {
        List<Batch> batches = List.of(
                b(1, "LATE", TODAY.plusMonths(12), 10),
                b(2, "SOON", TODAY.plusMonths(2), 3));
        List<Allocation> a = BatchAllocator.allocate(batches, n(5), TODAY, Mode.SALE);
        assertEquals(2, a.size());
        assertEquals(2, a.get(0).batchId());
        assertEquals(0, a.get(0).quantity().compareTo(n(3)));
        assertEquals(1, a.get(1).batchId());
        assertEquals(0, a.get(1).quantity().compareTo(n(2)));
    }

    @Test
    void saleSkipsExpiredBatches() throws Exception {
        List<Batch> batches = List.of(
                b(1, "OLD", TODAY.minusDays(1), 10),
                b(2, "GOOD", TODAY.plusMonths(6), 10));
        List<Allocation> a = BatchAllocator.allocate(batches, n(5), TODAY, Mode.SALE);
        assertEquals(1, a.size());
        assertEquals(2, a.get(0).batchId());
    }

    @Test
    void batchExpiringTodayIsStillSellable() throws Exception {
        List<Allocation> a = BatchAllocator.allocate(
                List.of(b(1, "TODAY", TODAY, 5)), n(5), TODAY, Mode.SALE);
        assertEquals(1, a.get(0).batchId());
    }

    @Test
    void removeAnyIncludesExpiredFirst() throws Exception {
        List<Batch> batches = List.of(
                b(1, "GOOD", TODAY.plusMonths(6), 10),
                b(2, "OLD", TODAY.minusDays(10), 4));
        List<Allocation> a = BatchAllocator.allocate(batches, n(6), TODAY, Mode.REMOVE_ANY);
        assertEquals(2, a.get(0).batchId());
        assertEquals(0, a.get(0).quantity().compareTo(n(4)));
        assertEquals(1, a.get(1).batchId());
    }

    @Test
    void nullExpiryGoesLast() throws Exception {
        List<Batch> batches = List.of(
                b(1, "NOEXP", null, 10),
                b(2, "DATED", TODAY.plusYears(3), 10));
        List<Allocation> a = BatchAllocator.allocate(batches, n(12), TODAY, Mode.SALE);
        assertEquals(2, a.get(0).batchId());
        assertEquals(1, a.get(1).batchId());
    }

    @Test
    void insufficientStockReportsUsableAndExpired() {
        List<Batch> batches = List.of(
                b(1, "OLD", TODAY.minusDays(1), 7),
                b(2, "GOOD", TODAY.plusMonths(6), 3));
        InsufficientStockException e = assertThrows(InsufficientStockException.class,
                () -> BatchAllocator.allocate(batches, n(5), TODAY, Mode.SALE));
        assertEquals(0, e.usable.compareTo(n(3)));
        assertEquals(0, e.expired.compareTo(n(7)));
        assertEquals(0, e.requested.compareTo(n(5)));
    }

    @Test
    void emptyStockIsRefused() {
        assertThrows(InsufficientStockException.class,
                () -> BatchAllocator.allocate(List.of(), n(1), TODAY, Mode.SALE));
    }

    @Test
    void nonPositiveQuantityIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> BatchAllocator.allocate(List.of(b(1, "A", null, 5)), n(0), TODAY, Mode.SALE));
    }

    @Test
    void fractionalQuantitiesWork() throws Exception {
        List<Batch> batches = List.of(new Batch(1, "A", TODAY.plusMonths(1), new BigDecimal("0.5")),
                new Batch(2, "B", TODAY.plusMonths(2), new BigDecimal("2")));
        List<Allocation> a = BatchAllocator.allocate(batches, new BigDecimal("1.25"), TODAY, Mode.SALE);
        assertEquals(0, a.get(0).quantity().compareTo(new BigDecimal("0.5")));
        assertEquals(0, a.get(1).quantity().compareTo(new BigDecimal("0.75")));
    }

    // ── Batch & expiry design (16-Dec-2026): "Test Tab 10s" with three batches ──
    //   A1: expired last month, 20 packs   B2: expires in 20 days, 10 packs   C3: expires in 18 months, 50 packs

    private static List<Batch> testTab() {
        return List.of(
                b(1, "A1", TODAY.minusMonths(1), 20),
                b(2, "B2", TODAY.plusDays(20), 10),
                b(3, "C3", TODAY.plusMonths(18), 50));
    }

    @Test
    @org.junit.jupiter.api.DisplayName("BT-01 a sale takes the earliest unexpired batch (B2), never expired A1")
    void bt01_saleTakesB2() throws Exception {
        List<Allocation> a = BatchAllocator.allocate(testTab(), n(5), TODAY, Mode.SALE);
        assertEquals(1, a.size());
        assertEquals("B2", a.get(0).batchNumber());
        assertEquals(0, a.get(0).quantity().compareTo(n(5)));
    }

    @Test
    @org.junit.jupiter.api.DisplayName("BT-02 a sale larger than B2 continues into C3 (10 + 5)")
    void bt02_saleSpansB2AndC3() throws Exception {
        List<Allocation> a = BatchAllocator.allocate(testTab(), n(15), TODAY, Mode.SALE);
        assertEquals(2, a.size());
        assertEquals("B2", a.get(0).batchNumber());
        assertEquals(0, a.get(0).quantity().compareTo(n(10)));
        assertEquals("C3", a.get(1).batchNumber());
        assertEquals(0, a.get(1).quantity().compareTo(n(5)));
    }

    @Test
    @org.junit.jupiter.api.DisplayName("BT-03 usable stock is 60; asking 61 is refused and reports 20 expired")
    void bt03_expiredNotCountedAsStock() {
        InsufficientStockException e = assertThrows(InsufficientStockException.class,
                () -> BatchAllocator.allocate(testTab(), n(61), TODAY, Mode.SALE));
        assertEquals(0, e.usable.compareTo(n(60)));
        assertEquals(0, e.expired.compareTo(n(20)));
    }

    @Test
    @org.junit.jupiter.api.DisplayName("BT-04 only expired stock left: nothing can be sold")
    void bt04_onlyExpiredLeft() {
        InsufficientStockException e = assertThrows(InsufficientStockException.class,
                () -> BatchAllocator.allocate(List.of(b(1, "A1", TODAY.minusMonths(1), 20)), n(1), TODAY, Mode.SALE));
        assertEquals(0, e.usable.signum());
        assertEquals(0, e.expired.compareTo(n(20)));
    }

    @Test
    @org.junit.jupiter.api.DisplayName("BT-08 a supplier return (any stock) sends expired A1 back first")
    void bt08_returnTakesExpiredFirst() throws Exception {
        List<Allocation> a = BatchAllocator.allocate(testTab(), n(25), TODAY, Mode.REMOVE_ANY);
        assertEquals("A1", a.get(0).batchNumber());
        assertEquals(0, a.get(0).quantity().compareTo(n(20)));
        assertEquals("B2", a.get(1).batchNumber());
        assertEquals(0, a.get(1).quantity().compareTo(n(5)));
    }
}
