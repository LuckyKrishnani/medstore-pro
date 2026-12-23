package com.medstore.controller;

import com.medstore.model.BillChecks;
import com.medstore.model.BillDraft;
import com.medstore.model.PurchaseItem;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/** A scanned line shown on the Purchase screen and put back keeps every figure of the bill. */
class ScannedLinesTest {

    private static BigDecimal b(String s) { return new BigDecimal(s); }

    private static BillDraft.Line line() {
        BillDraft.Line l = new BillDraft.Line();
        l.no = 1;
        l.nameOnBill = "RISEK INFUSI0N 40MG";
        l.batch = "430PA5";
        l.expiry = LocalDate.now().plusYears(2).withDayOfMonth(1);
        l.qty = b("120"); l.bonus = b("0"); l.tradePrice = b("495.55"); l.mrp = b("583"); l.salePrice = b("583");
        l.discountAmt = b("14866.50"); l.salesTaxAmt = b("446"); l.furtherTaxAmt = b("38"); l.advanceTaxAmt = b("223");
        return l;
    }

    @Test void theSameNetOnBothScreens() {
        BillDraft.Line l = line();
        PurchaseItem p = ScannedLines.item(l);
        assertEquals("RISEK INFUSI0N 40MG", p.getMedicineName(), "not matched: the name as printed");
        assertEquals(0, l.net().compareTo(p.getNetAmount()));
        BigDecimal net = l.net();
        ScannedLines.put(p, l);
        assertEquals(0, net.compareTo(l.net()));
        assertEquals(b("14866.50"), l.discountAmt);
        assertEquals(0, l.medicineId, "changing a value does not choose a medicine");

        l.discountAmt = l.salesTaxAmt = l.furtherTaxAmt = l.advanceTaxAmt = null;   // a bill that prints percentages
        l.discountPct = b("5"); l.taxPct = b("1");
        assertEquals(0, l.net().compareTo(ScannedLines.item(l).getNetAmount()));
    }

    @Test void aLineCorrectedByAPersonHasNothingLeftToCheck() {
        BillDraft d = new BillDraft();
        BillDraft.Line l = line();
        l.confidence = "low";
        l.unclear.add(BillDraft.Field.BATCH);
        l.printedNet = b("1");
        l.match = BillDraft.CHECK;
        d.lines.add(l);
        assertEquals(BillChecks.Level.RED, BillChecks.worst(BillChecks.check(d, LocalDate.now()), 1));

        PurchaseItem p = ScannedLines.item(l);
        p.setMedicineId(7);
        p.setMedicineName("RISEK 40MG INJ");
        p.setMfgDate("01/2026");
        p.setQuantity(b("12"));
        ScannedLines.put(p, l);
        assertNull(BillChecks.worst(BillChecks.check(d, LocalDate.now()), 1));
        assertEquals(7, l.medicineId);
        assertEquals("RISEK INFUSI0N 40MG", l.nameOnBill, "kept, to be remembered for the next bill");
        assertEquals("01/2026", ScannedLines.item(l).getMfgDate());
        assertEquals(b("12"), l.qty);
    }

    @Test void aLineAddedByHandIsComplete() {
        BillDraft d = new BillDraft();
        PurchaseItem p = ScannedLines.item(line());
        p.setMedicineId(9);
        BillDraft.Line l = ScannedLines.added(p);
        l.no = 1;
        d.lines.add(l);
        assertNull(BillChecks.worst(BillChecks.check(d, LocalDate.now()), 1));
    }
}
