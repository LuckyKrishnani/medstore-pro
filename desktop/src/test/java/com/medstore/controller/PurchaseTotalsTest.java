package com.medstore.controller;

import com.medstore.model.PurchaseItem;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Purchase Invoice: per-line Disc % / Tax %, the Advance Tax, and what is saved as the totals. */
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

    @Test void totalsAddLineDiscountTaxAndAdvanceTax() {
        PurchaseItem a = line("10", "100", "10", "5");    // 1000 − 100 + 45 = 945
        a.setAdvanceTaxPercent(new BigDecimal("2"));      // + 2 % of 945 = 18.90 → 963.90
        var t = PurchaseController.totals(List.of(a,
                line("2", "250", "0", "0")));             //  500             = 500
        assertEquals(new BigDecimal("1500.00"), t.subtotal());
        assertEquals(new BigDecimal("100.00"), t.discount());
        assertEquals(new BigDecimal("18.90"), t.advanceTax());
        assertEquals(new BigDecimal("63.90"), t.tax());      // 45 sales tax + 18.90 advance tax
        assertEquals(new BigDecimal("1463.90"), t.total());
        assertEquals(0, t.subtotal().subtract(t.discount()).add(t.tax()).compareTo(t.total()));
    }

    @Test void eachTaxIsShownOnItsOwnAndAdvanceTaxCanBeRupees() {
        PurchaseItem a = line("10", "100", "10", "17");   // 900, sales tax 153
        a.setFurtherTaxAmount(new BigDecimal("36"));      // further tax 36 → 1089
        a.setAdvanceTaxPercent(new BigDecimal("0.5"));    // 0.5 % of 1089 = 5.45 (5.445 rounded up)
        PurchaseItem b = line("2", "250", "0", "0");      // 500
        b.setSalesTaxAmount(new BigDecimal("85"));        // sales tax typed in Rs → 585
        b.setAdvanceTaxPercent(new BigDecimal("0.5"));
        b.setAdvanceTaxAmount(new BigDecimal("3"));       // typed in Rs: wins over the %
        var t = PurchaseController.totals(List.of(a, b));
        assertEquals(new BigDecimal("238.00"), t.salesTax());
        assertEquals(new BigDecimal("36.00"), t.furtherTax());
        assertEquals(new BigDecimal("8.45"), t.advanceTax());
        assertEquals(new BigDecimal("282.45"), t.tax());
        assertEquals(new BigDecimal("1682.45"), t.total());
    }

    @Test void discountCanBeTypedInRupees() {
        PurchaseItem p = line("10", "100", "0", "17");
        p.setDiscountAmount(new BigDecimal("75"));        // Rs 75 off 1000 → 925, sales tax 157.25
        assertEquals(new BigDecimal("75.00"), p.getDiscount());
        assertEquals(new BigDecimal("925.00"), p.getTaxableAmount());
        assertEquals(new BigDecimal("1082.25"), p.getNetAmount());
        var t = PurchaseController.totals(List.of(p));
        assertEquals(new BigDecimal("75.00"), t.discount());
        assertEquals(new BigDecimal("1082.25"), t.total());
    }

    @Test void oldBillLevelAdvanceTaxIsSharedOutToTheLines() {
        PurchaseItem a = line("10", "100", "0", "0");     // 1000
        PurchaseItem b = line("1", "500", "0", "0");      //  500
        List<PurchaseItem> lines = List.of(a, b);
        PurchaseController.spreadBillTax(lines, new BigDecimal("10.01"));   // saved before the column existed
        assertEquals(new BigDecimal("6.67"), a.getAdvanceTax());
        assertEquals(new BigDecimal("3.34"), b.getAdvanceTax(), "the last line takes the paisa left over");
        var t = PurchaseController.totals(lines);
        assertEquals(new BigDecimal("10.01"), t.advanceTax());
        assertEquals(new BigDecimal("1510.01"), t.total());
        PurchaseController.spreadBillTax(lines, t.tax());  // already per line: nothing changes
        assertEquals(new BigDecimal("6.67"), a.getAdvanceTax());
    }

    @Test void noDiscountOrTaxIsTheTpTotal() {
        var t = PurchaseController.totals(List.of(line("3", "40", "0", "0")));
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
        p.setAdvanceTaxPercent(new BigDecimal("0.5"));    // advance tax 0.5 % of 1089
        var t = PurchaseController.totals(List.of(p));
        assertEquals(new BigDecimal("1094.45"), p.getNetAmount());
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
