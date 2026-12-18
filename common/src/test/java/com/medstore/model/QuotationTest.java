package com.medstore.model;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/** Rules of the quick quotation ("Quotation format", 18-Dec-2026). */
class QuotationTest {

    @Test
    void numberFormatPerBranchAndYear() {
        assertEquals("QT-BR001-2026-0007", Quotation.number("BR001", 2026, 7));
        assertEquals("QT-BR002-2027-0001", Quotation.number("BR002", 2027, 1));
        assertEquals("QT-BR001-2026-12345", Quotation.number("BR001", 2026, 12345));
    }

    @Test
    void validTillFollowsDateAndDays() {
        Quotation q = new Quotation();
        q.quotationDate = LocalDate.of(2026, 12, 18);
        assertEquals(LocalDate.of(2027, 1, 2), q.validTill());          // default 15 days
        q.validDays = 7;
        assertEquals(LocalDate.of(2026, 12, 25), q.validTill());
        q.validDays = 30;
        assertEquals(LocalDate.of(2027, 1, 17), q.validTill());
    }

    @Test
    void priceParsing() {
        assertEquals(new BigDecimal("1250.00"), Quotation.parsePrice("1,250"));
        assertEquals(new BigDecimal("85.50"), Quotation.parsePrice("85.5"));
        assertEquals(new BigDecimal("0.50"), Quotation.parsePrice(".5"));
        assertNull(Quotation.parsePrice(""));
        assertNull(Quotation.parsePrice("0"));
        assertNull(Quotation.parsePrice("-5"));
        assertNull(Quotation.parsePrice("12.3.4"));
        assertNull(Quotation.parsePrice("12a"));
        assertNull(Quotation.parsePrice("1.234"));
    }

    @Test
    void typingAllowsDigitsAndOnePoint() {
        assertTrue(Quotation.acceptsPriceTyping(""));
        assertTrue(Quotation.acceptsPriceTyping("1250"));
        assertTrue(Quotation.acceptsPriceTyping("1,250."));
        assertTrue(Quotation.acceptsPriceTyping("1250.75"));
        assertFalse(Quotation.acceptsPriceTyping("12.5.1"));
        assertFalse(Quotation.acceptsPriceTyping("12.345"));
        assertFalse(Quotation.acceptsPriceTyping("abc"));
        assertFalse(Quotation.acceptsPriceTyping("-1"));
    }

    @Test
    void thousandsSeparatorsWhileTyping() {
        assertEquals("1,250", Quotation.groupTyping("1250"));
        assertEquals("1,234,567.5", Quotation.groupTyping("1234567.5"));
        assertEquals("999", Quotation.groupTyping("999"));
        assertEquals("12.", Quotation.groupTyping("12."));
        assertEquals("7", Quotation.groupTyping("007"));
        assertEquals("1,250.00", Quotation.formatPrice(new BigDecimal("1250")));
    }

    @Test
    void duplicateNameFoundIgnoringCaseAndSpaces() {
        Quotation q = new Quotation();
        q.items.add(new Quotation.Item("Panadol 500mg", new BigDecimal("30")));
        q.items.add(new Quotation.Item("Augmentin 625mg", new BigDecimal("400")));
        assertEquals(2, q.lineWithName("  augmentin   625MG "));
        assertEquals(0, q.lineWithName("Augmentin 1g"));
        assertEquals(0, q.lineWithName(" "));
    }

    @Test
    void renumberAfterRemoval() {
        Quotation q = new Quotation();
        q.items.add(new Quotation.Item("A", BigDecimal.ONE));
        q.items.add(new Quotation.Item("B", BigDecimal.ONE));
        q.items.add(new Quotation.Item("C", BigDecimal.ONE));
        q.items.remove(0);
        q.renumber();
        assertEquals(1, q.items.get(0).lineNo);
        assertEquals(2, q.items.get(1).lineNo);
    }

    @Test
    void whatsAppTextIsPlainAndComplete() {
        Quotation q = new Quotation();
        q.quotationNo = "QT-BR001-2026-0007";
        q.quotationDate = LocalDate.of(2026, 12, 18);
        q.customerName = "Civil Hospital Mithi";
        q.items.add(new Quotation.Item("Panadol 500mg", new BigDecimal("1250")));
        String t = q.whatsAppText("Darshan Drug Agency");
        assertTrue(t.startsWith("*Darshan Drug Agency*"));
        assertTrue(t.contains("QT-BR001-2026-0007"));
        assertTrue(t.contains("To: Civil Hospital Mithi"));
        assertFalse(t.contains("Ref:"));
        assertTrue(t.contains("1. Panadol 500mg — Rs 1,250.00"));
        assertTrue(t.contains("Valid till: 02-Jan-2027"));
        assertTrue(t.contains("Total items quoted: 1"));
        assertFalse(t.contains("<"));
    }

    @Test
    void titleCaseOneCapitalPerWord() {
        assertEquals("Panadol Extra 500mg Tab", Quotation.titleCase("PANADOL extra 500MG tab"));
        assertEquals("Co-Amoxiclav 1.2g Inj (Vial)", Quotation.titleCase("co-amoxiclav  1.2G INJ (vial)"));
        assertEquals("Coxyzin 1x10's", Quotation.titleCase("COXYZIN 1X10'S"));
        assertNull(Quotation.titleCase(null));
    }

    @Test
    void catalogueNameSplitsIntoNameAndPak() {
        assertArrayEquals(new String[]{"Augmentin", "90ml"}, Quotation.splitPack("Augmentin (90ml)"));
        assertArrayEquals(new String[]{"Coxyzin", "1x10's"}, Quotation.splitPack("Coxyzin (1x10's)"));
        assertArrayEquals(new String[]{"Panadol (Extra)", null}, Quotation.splitPack("Panadol (Extra)"));   // no number: not a pak size
        assertArrayEquals(new String[]{"Brufen 400mg", null}, Quotation.splitPack("Brufen 400mg"));
        assertEquals(Quotation.matchKey("augmentin"), Quotation.matchKey("Augmentin (90ml)"));
        assertNotEquals(Quotation.matchKey("Augmentin BD"), Quotation.matchKey("Augmentin (90ml)"));
    }

    @Test
    void duplicateIsSameNameAndSamePak() {
        Quotation q = new Quotation();
        q.items.add(new Quotation.Item("Augmentin", "90ml", new BigDecimal("300")));
        assertEquals(1, q.lineWith("AUGMENTIN", " 90ml "));
        assertEquals(0, q.lineWith("Augmentin", "1x6"));
    }

    @Test
    void whatsAppShowsPakSizeAndTitleCase() {
        Quotation q = new Quotation();
        q.quotationDate = LocalDate.of(2026, 12, 18);
        q.items.add(new Quotation.Item("AUGMENTIN", "90ml", new BigDecimal("300")));
        assertTrue(q.whatsAppText("Darshan Drug Agency").contains("1. Augmentin (90ml) — Rs 300.00"));
    }
}
