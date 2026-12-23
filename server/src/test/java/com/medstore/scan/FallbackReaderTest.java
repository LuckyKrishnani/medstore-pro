package com.medstore.scan;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FallbackReaderTest {

    private static BillReading reading(String notes) {
        return new BillReading(new BillReading.Distributor("", "", ""), "1", "", List.of(), null, List.of(), notes);
    }

    @Test void onlineFirstThenTheFreeReader() throws Exception {
        BillReader online = p -> { throw new BillReader.BillReadException("no internet", null, true); };
        BillReader offline = p -> new BillReader.Result(reading("Read offline."), "{}", OcrBillReader.NAME);
        BillReader.Result r = FallbackReader.of(online, offline).read(List.of());
        assertEquals(OcrBillReader.NAME, r.readerName());
        assertTrue(r.reading().notes().startsWith("The online reader could not be used (no internet)."));
    }

    @Test void whenBothFailTheOnlineReasonIsKept() {
        BillReader online = p -> { throw new BillReader.BillReadException("busy", null, true); };
        BillReader offline = p -> { throw new BillReader.BillReadException("no lines"); };
        BillReader.BillReadException e = assertThrows(BillReader.BillReadException.class,
                () -> FallbackReader.of(online, offline).read(List.of()));
        assertEquals("busy", e.getMessage());
        assertTrue(e.temporary());
    }

    @Test void oneReaderAlone() {
        BillReader only = p -> null;
        assertSame(only, FallbackReader.of(only, null));
        assertSame(only, FallbackReader.of(null, only));
        assertNull(FallbackReader.of(null, null));
    }
}
