package com.medstore.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Hospital invoice: each optional column (Pak Size, MFG Comp, Batch No, MFG Date, Exp Date) on its own. */
class HospitalInvoiceColumnsTest {

    @Test void everyColumnIsPrintedUntilUnticked() {
        HospitalInvoice inv = new HospitalInvoice();
        for (String c : HospitalInvoice.OPTIONAL_COLUMNS) assertTrue(inv.shows(c), c);
        assertNull(inv.getHiddenColumns());
    }

    @Test void eachColumnIsHiddenSeparately() {
        HospitalInvoice inv = new HospitalInvoice();
        inv.setShown(HospitalInvoice.MFG_COMP, false);
        inv.setShown(HospitalInvoice.EXP_DATE, false);
        assertEquals("MFG_COMP,EXP_DATE", inv.getHiddenColumns());
        assertTrue(inv.shows(HospitalInvoice.BATCH_NO));
        assertTrue(inv.shows(HospitalInvoice.MFG_DATE));
        assertFalse(inv.shows(HospitalInvoice.MFG_COMP));

        inv.setShown(HospitalInvoice.MFG_COMP, true);
        inv.setShown(HospitalInvoice.EXP_DATE, true);
        assertNull(inv.getHiddenColumns(), "all ticked again = nothing stored");
    }

    @Test void savedValueReadsBack() {
        HospitalInvoice inv = new HospitalInvoice();
        inv.setHiddenColumns("BATCH_NO,MFG_DATE");
        assertFalse(inv.shows(HospitalInvoice.BATCH_NO));
        assertFalse(inv.shows(HospitalInvoice.MFG_DATE));
        assertTrue(inv.shows(HospitalInvoice.PAK_SIZE));
    }
}
