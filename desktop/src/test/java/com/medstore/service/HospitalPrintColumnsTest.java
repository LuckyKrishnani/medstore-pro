package com.medstore.service;

import com.medstore.model.HospitalInvoice;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

/** Printed hospital bill: unticked columns are left off and the description takes their width. */
class HospitalPrintColumnsTest {

    @Test void allColumnsByDefault() {
        int[] cols = HospitalPrintService.printedColumns(new HospitalInvoice());
        assertEquals(10, cols.length);
        assertEquals(100.0, Arrays.stream(HospitalPrintService.widths(cols)).sum(), 0.1);
    }

    @Test void untickedColumnsAreLeftOff() {
        HospitalInvoice inv = new HospitalInvoice();
        inv.setShown(HospitalInvoice.MFG_COMP, false);
        inv.setShown(HospitalInvoice.BATCH_NO, false);
        int[] cols = HospitalPrintService.printedColumns(inv);
        assertArrayEquals(new int[]{0, 1, 2, 5, 6, 7, 8, 9}, cols);   // no MFG COMP (3), no BATCH NO (4)
        double[] w = HospitalPrintService.widths(cols);
        assertEquals(100.0, Arrays.stream(w).sum(), 0.1);
        double[] all = HospitalPrintService.widths(HospitalPrintService.printedColumns(new HospitalInvoice()));
        assertTrue(w[1] > all[1], "the description gets wider");
    }

    @Test void ntnNumbersAreOnTheBill() {
        HospitalInvoice inv = new HospitalInvoice();
        inv.setCustomerName("City Hospital");
        inv.setStoreNtn("7654321-0");
        inv.setCustomerNtn("1234567-8");
        String html = new HospitalPrintService().buildHtml(inv);
        assertTrue(html.contains(">7654321-0</span>"), "ours, with the invoice details");
        assertTrue(html.contains("NTN: 1234567-8"), "the hospital's, under Bill To");
        inv.setStoreNtn("");
        inv.setCustomerNtn(null);
        assertFalse(new HospitalPrintService().buildHtml(inv).contains("NTN"), "left off when empty");
    }
}
