package com.medstore.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/** Strip / pack rules (design of 17-Dec-2026). Test Tab: 10 strips per pack, pack Rs 500, MRP Rs 520. */
class SaleUnitsTest {

    private static BigDecimal d(String v) { return new BigDecimal(v); }

    @Test @DisplayName("SP-01: strip price = pack price / strips, rounded to the rupee; 2 strips = Rs 100")
    void stripPrice() {
        BigDecimal p = SaleUnits.stripPrice(d("500"), null, d("520"), 10);
        assertEquals(0, p.compareTo(d("50")));
        assertEquals(0, p.multiply(d("2")).compareTo(d("100")));
        // never above the strip MRP: 515 / 10 = 51.5 would round to 52 > 51.50, so 51
        assertEquals(0, SaleUnits.stripPrice(d("515"), null, d("515"), 10).compareTo(d("51")));
        // a strip price set at purchase wins
        assertEquals(0, SaleUnits.stripPrice(d("500"), d("48"), d("520"), 10).compareTo(d("48")));
    }

    @Test @DisplayName("SP-01: 28 strips are shown as 2 packs + 8 strips")
    void describe() {
        assertEquals("2 packs + 8 strips", SaleUnits.describe(d("2.8"), 10));
        assertEquals("3 packs", SaleUnits.describe(d("3"), 10));
        assertEquals("1 pack", SaleUnits.describe(d("1"), 1));
        assertEquals("1 strip", SaleUnits.describe(d("0.1"), 10));
        assertEquals("0", SaleUnits.describe(BigDecimal.ZERO, 10));
    }

    @Test @DisplayName("SP-03: 1.5 strips or a fraction is not a whole unit")
    void wholeOnly() {
        assertFalse(SaleUnits.isWholePositive(d("1.5")));
        assertFalse(SaleUnits.isWholePositive(d("0")));
        assertFalse(SaleUnits.isWholePositive(d("-1")));
        assertTrue(SaleUnits.isWholePositive(d("2.000")));
    }

    @Test @DisplayName("SP-04: a medicine not sold by strip counts 1 strip per pack (pack only)")
    void packOnly() {
        assertEquals(1, SaleUnits.perPack(false, 10));
        assertEquals(1, SaleUnits.perPack(true, 1));
        assertEquals(10, SaleUnits.perPack(true, 10));
        assertEquals(10, SaleUnits.stripsPerUnit("PACK", 10));
        assertEquals(1, SaleUnits.stripsPerUnit("STRIP", 10));
    }

    @Test @DisplayName("SP-05: strip MRP = pack MRP / strips (Rs 52)")
    void stripMrp() {
        assertEquals(0, SaleUnits.stripMrp(d("520"), 10).compareTo(d("52")));
        assertNull(SaleUnits.stripMrp(BigDecimal.ZERO, 10));
    }

    @Test @DisplayName("SP-06: 2 packs + 1 bonus pack = 30 strips")
    void purchaseInPacks() {
        assertEquals(0, SaleUnits.exactStrips(d("3"), 10).compareTo(d("30")));
    }

    @Test @DisplayName("SP-07: old 2.3 packs = 23 strips; 2.35 packs goes on the recount list")
    void oldStock() {
        assertTrue(SaleUnits.onGrid(d("2.3"), 10));
        assertEquals(23, SaleUnits.wholeStrips(d("2.3"), 10));
        assertEquals("2 packs + 3 strips", SaleUnits.describe(d("2.3"), 10));
        assertFalse(SaleUnits.onGrid(d("2.35"), 10));
        assertEquals(23, SaleUnits.wholeStrips(d("2.35"), 10));
        assertTrue(SaleUnits.describe(d("2.35"), 10).contains("recount"));
        // 4-decimal thirds still count as whole strips
        assertTrue(SaleUnits.onGrid(d("0.3333"), 3));
        assertEquals(1, SaleUnits.wholeStrips(d("0.3333"), 3));
    }
}
