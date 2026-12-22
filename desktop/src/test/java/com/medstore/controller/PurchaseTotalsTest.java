package com.medstore.controller;

import com.medstore.model.PurchaseItem;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Purchase Invoice: per-line Disc % / Tax %, the Bill Tax %, and what is saved as the totals. */
class PurchaseTotalsTest {

    private static PurchaseItem line(String qty, String tp, String disc, String tax) {
        PurchaseItem p = new PurchaseItem();
        p.setQuantity(new BigDecimal(qty));
        p.setPurchasePrice(new BigDecimal(tp));
        p.setDiscountPercent(new BigDecimal(disc));
        p.setTaxPercent(new BigDecimal(tax));
        return p;
    }

    @Test void lineAmountTakesDiscountThenTax() {
        // 10 × 100 = 1000, less 10 % = 900, plus 5 % = 945
        assertEquals(new BigDecimal("945.00"), PurchaseController.lineAmount(
                new BigDecimal("10"), new BigDecimal("100"), new BigDecimal("10"), new BigDecimal("5")));
        assertEquals(new BigDecimal("1000.00"), PurchaseController.lineAmount(
                new BigDecimal("10"), new BigDecimal("100"), BigDecimal.ZERO, BigDecimal.ZERO));
    }

    @Test void totalsAddLineDiscountTaxAndBillTax() {
        var t = PurchaseController.totals(List.of(
                line("10", "100", "10", "5"),     // 1000 − 100 + 45 = 945
                line("2", "250", "0", "0")),      //  500             = 500
                new BigDecimal("2"));             // bill tax 2 % of 1445 = 28.90
        assertEquals(new BigDecimal("1500.00"), t.subtotal());
        assertEquals(new BigDecimal("100.00"), t.discount());
        assertEquals(new BigDecimal("73.90"), t.tax());      // 45 line tax + 28.90 bill tax
        assertEquals(new BigDecimal("1473.90"), t.total());
        assertEquals(0, t.subtotal().subtract(t.discount()).add(t.tax()).compareTo(t.total()));
    }

    @Test void eachTaxIsShownOnItsOwnAndAdvanceTaxCanBeRupees() {
        PurchaseItem a = line("10", "100", "10", "17");   // 900, sales tax 153
        a.setFurtherTaxAmount(new BigDecimal("36"));      // further tax 36 → 1089
        PurchaseItem b = line("2", "250", "0", "0");      // 500
        b.setSalesTaxAmount(new BigDecimal("85"));        // sales tax typed in Rs → 585
        var byPct = PurchaseController.totals(List.of(a, b), new BigDecimal("1"));   // 1 % of 1674 = 16.74
        assertEquals(new BigDecimal("238.00"), byPct.salesTax());
        assertEquals(new BigDecimal("36.00"), byPct.furtherTax());
        assertEquals(new BigDecimal("16.74"), byPct.advanceTax());
        assertEquals(new BigDecimal("290.74"), byPct.tax());
        assertEquals(new BigDecimal("1690.74"), byPct.total());
        var byRs = PurchaseController.totals(List.of(a, b), new BigDecimal("1"), new BigDecimal("20.5"));
        assertEquals(new BigDecimal("20.50"), byRs.advanceTax(), "rupees typed win over the %");
        assertEquals(new BigDecimal("1694.50"), byRs.total());
    }

    @Test void noDiscountOrTaxIsTheTpTotal() {
        var t = PurchaseController.totals(List.of(line("3", "40", "0", "0")), BigDecimal.ZERO);
        assertEquals(new BigDecimal("120.00"), t.total());
        assertEquals(new BigDecimal("0.00"), t.discount());
        assertEquals(new BigDecimal("0.00"), t.tax());
    }

    @Test void taxPercentAndAmountWorkOutEachOther() {
        BigDecimal taxable = new BigDecimal("900.00");
        assertEquals(new BigDecimal("153.00"), PurchaseController.amountOf(new BigDecimal("17"), taxable));
        assertEquals(new BigDecimal("17.00"), PurchaseController.percentOf(new BigDecimal("153"), taxable));
        assertEquals(new BigDecimal("4.00"), PurchaseController.percentOf(new BigDecimal("36"), taxable));
        assertNull(PurchaseController.percentOf(new BigDecimal("36"), BigDecimal.ZERO), "no value to work it out on");
    }

    @Test void furtherTaxCountsInTheTotals() {
        PurchaseItem p = line("10", "100", "10", "17");   // 900 + 153 sales tax
        p.setFurtherTaxAmount(new BigDecimal("36"));      // + 36 further tax (4 %)
        var t = PurchaseController.totals(List.of(p), new BigDecimal("0.5")); // advance tax 0.5 % of 1089
        assertEquals(new BigDecimal("1089.00"), p.getNetAmount());
        assertEquals(new BigDecimal("194.45"), t.tax());  // 153 + 36 + 5.45
        assertEquals(new BigDecimal("1094.45"), t.total());
    }

    @Test void barcodesAreToldApartFromNames() {
        assertTrue(PurchaseController.looksLikeBarcode("8964000123456"));
        assertFalse(PurchaseController.looksLikeBarcode("panadol"));
        assertFalse(PurchaseController.looksLikeBarcode("pan 500"));
        assertFalse(PurchaseController.looksLikeBarcode("12345"));
    }
}
