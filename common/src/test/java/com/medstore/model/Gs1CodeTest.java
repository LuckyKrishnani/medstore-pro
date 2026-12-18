package com.medstore.model;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/** GS1 pack barcodes: product code + batch + expiry in one scan. */
class Gs1CodeTest {

    @Test @DisplayName("bracketed form gives product, batch and expiry")
    void bracketed() {
        Gs1Code g = Gs1Code.parse("(01)08901234567890(17)280630(10)c 3").orElseThrow();
        assertEquals("08901234567890", g.gtin());
        assertEquals("C3", g.batchNo());
        assertEquals(LocalDate.of(2028, 6, 30), g.expiry());
    }

    @Test @DisplayName("raw scan with GS separator, serial after the batch")
    void rawWithSeparator() {
        Gs1Code g = Gs1Code.parse("]d2010890123456789017280600" + "10B2X\u001d21SER123").orElseThrow();
        assertEquals("B2X", g.batchNo());
        assertEquals(LocalDate.of(2028, 6, 30), g.expiry(), "day 00 means month end");
    }

    @Test @DisplayName("raw scan with serial first and batch last")
    void rawSerialFirst() {
        Gs1Code g = Gs1Code.parse("0108901234567890" + "21ABC\u001d" + "17271231" + "10LOT9").orElseThrow();
        assertEquals("LOT9", g.batchNo());
        assertEquals(LocalDate.of(2027, 12, 31), g.expiry());
    }

    @Test @DisplayName("plain EAN-13 / GTIN-14 barcodes are not GS1 codes")
    void plainBarcode() {
        assertTrue(Gs1Code.parse("8901234567890").isEmpty());
        assertTrue(Gs1Code.parse("08901234567890").isEmpty());
        assertTrue(Gs1Code.parse("ABC123").isEmpty());
        assertTrue(Gs1Code.parse("(01)123").isEmpty());
        assertTrue(Gs1Code.parse("(01)08901234567890(17)281330").isEmpty(), "month 13");
    }

    @Test @DisplayName("product code matches EAN-13 and UPC-A barcodes")
    void candidates() {
        Gs1Code g = Gs1Code.parse("(01)00012345678905(10)A").orElseThrow();
        assertArrayEquals(new String[]{"00012345678905", "0012345678905", "012345678905"}, g.barcodeCandidates());
        assertNull(Gs1Code.parse("(01)08901234567890").orElseThrow().batchNo());
    }
}
