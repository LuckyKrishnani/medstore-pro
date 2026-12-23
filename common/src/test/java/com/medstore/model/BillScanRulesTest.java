package com.medstore.model;

import com.medstore.model.BillChecks.Issue;
import com.medstore.model.BillChecks.Level;
import com.medstore.model.BillDraft.Field;
import com.medstore.model.BillDraft.Line;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Name matching and safety checks of the scanned-bill design (BS-07, BS-09 … BS-13). */
class BillScanRulesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 18);

    // ── names ────────────────────────────────────────────────────────────────

    @Test
    void formsAndUnitsAreWrittenOneWay() {
        assertEquals("PANADOL 500MG TAB", BillNames.normalise("Panadol 500 mg Tablets"));
        assertEquals("PANADOL 500MG TAB", BillNames.normalise("PANADOL 500MG TABS."));
        assertEquals(BillNames.parse("Augmentin 625mg Tab 6's").key, BillNames.parse("AUGMENTIN TABLET 625 MG").key);
    }

    @Test
    void sameNameScoresHigh() {
        double s = BillNames.score(BillNames.parse("PANADOL 500MG TAB"), 0, BillNames.parse("Panadol Tablets 500 mg"), 200);
        assertTrue(s >= 0.86, "score " + s);
    }

    @Test
    void differentStrengthNeverMatches() {   // BS-07
        assertEquals(0, BillNames.score(BillNames.parse("PANADOL 500MG TAB"), 0, BillNames.parse("PANADOL 650MG TAB"), 0));
        assertEquals(0, BillNames.score(BillNames.parse("ARBI D 300/12.5MG"), 0, BillNames.parse("ARBI 300MG TAB"), 0));
    }

    @Test
    void differentPackIsOnlyACandidateNeverAutomatic() {
        // the same medicine sold in another pack: offered for a person to pick, never matched by itself
        double s = BillNames.score(BillNames.parse("ACTIM 5MG TAB 14S"), 0, BillNames.parse("ACTIM 5MG TAB 28S"), 0);
        assertTrue(s > 0.55 && s < 0.86, "score " + s);
        s = BillNames.score(BillNames.parse("ACTIM 5MG TAB"), 28, BillNames.parse("ACTIM 5MG TABLETS 14S"), 0);
        assertTrue(s > 0.55 && s < 0.86, "score " + s);
        assertEquals(20, BillNames.packUnits("2x10"));
        assertEquals(10, BillNames.packUnits("10's"));
        assertEquals(0, BillNames.packUnits("60ml"));
    }

    @Test
    void catalogueRemarksGiveThePackNotAStrength() {   // names from the real receipt of 19-03-2026
        BillNames.Parsed r = BillNames.parse("u-progest capsules 200mg (1 box = 1 strip)(1 strip = 10 capsules)");
        assertEquals(java.util.Set.of("200"), r.strengths);
        assertEquals(10, r.pack);
        assertEquals("CAP", r.form);
        assertEquals(14, BillNames.parse("somezol capsules 40mg (1 box = 2 strips) (1 strip = 7 capsules)").pack);
        assertEquals(1.0, BillNames.score(BillNames.parse("U PROGEST 200MG"), 0, r, 1), 0.001);
        assertEquals(1.0, BillNames.score(BillNames.parse("SYNFLEX 550MG TAB"), 0,
                BillNames.parse("synflex tablets 550mg (1 strip = 10 tablets)"), 1), 0.001);
        // "CUT" (loose strips) is not part of the name
        assertEquals(1.0, BillNames.score(BillNames.parse("MONTIGET 10MG CUT"), 0,
                BillNames.parse("montiget tablets 10mg (1 strip = 7 tablets)"), 1), 0.001);
        assertEquals(0, BillNames.score(BillNames.parse("MONTIGET 10MG CUT"), 0,
                BillNames.parse("montiget tablets 5mg (1 strip = 7 tablets)"), 1));
    }

    @Test
    void packWrittenWithoutSpacesIsAPackNotAStrength() {   // "PEROXA 20MG TAB 1X10S" on the real bill INV# 15902
        BillNames.Parsed b = BillNames.parse("PEROXA 20MG TAB 1X10S");
        assertEquals(java.util.Set.of("20"), b.strengths);
        assertEquals(10, b.pack);
        assertEquals(java.util.List.of("PEROXA"), b.words);
        assertEquals(java.util.List.of("SPASFON"), BillNames.parse("Spasfon (3x10's)").words);
        assertEquals(30, BillNames.parse("Spasfon (3x10's)").pack);
        // the record with the same strength wins over the one without
        double withStrength = BillNames.score(b, 0, BillNames.parse("peroxa tablets 20mg (1 box = 1 strip)(1 strip = 10 tablets)"), 1);
        double without = BillNames.score(b, 0, BillNames.parse("Peroxa"), 1);
        assertEquals(1.0, withStrength, 0.001);
        assertTrue(withStrength - without >= 0.08);
    }

    @Test
    void capsuleNeverMatchesASyrup() {
        assertEquals(0, BillNames.score(BillNames.parse("SANGOBION CAP"), 0, BillNames.parse("Sangobion 120ml"), 1));
        assertTrue(BillNames.score(BillNames.parse("SANGOBION CAP"), 0, BillNames.parse("Sangobion (3x10s)"), 30) > 0.86);
    }

    @Test
    void differentFormNeverMatches() {
        assertEquals(0, BillNames.score(BillNames.parse("BRUFEN 100MG SYP"), 0, BillNames.parse("BRUFEN 100MG TAB"), 0));
    }

    @Test
    void companyIsACheck() {
        assertTrue(BillNames.companyAgrees("GSK", "GlaxoSmithKline Pakistan Ltd"));
        assertTrue(BillNames.companyAgrees("Searle", "SEARLE PAKISTAN LIMITED"));
        assertTrue(BillNames.companyAgrees(null, "Getz Pharma"));
        assertFalse(BillNames.companyAgrees("Getz Pharma", "Searle"));
    }

    // ── checks ───────────────────────────────────────────────────────────────

    private static Line goodLine() {
        Line l = new Line();
        l.no = 1;
        l.nameOnBill = "PANADOL 500MG TAB";
        l.match = BillDraft.MATCHED;
        l.matchedBy = "ALIAS";
        l.medicineId = 7;
        l.medicineName = "PANADOL 500MG TAB";
        l.batch = "B12";
        l.expiry = LocalDate.of(2028, 5, 31);
        l.qty = new BigDecimal("10");
        l.bonus = BigDecimal.ONE;
        l.tradePrice = new BigDecimal("100");
        l.discountPct = new BigDecimal("5");
        l.taxPct = BigDecimal.ZERO;
        l.mrp = new BigDecimal("130");
        l.salePrice = new BigDecimal("130");
        l.confidence = "high";
        return l;
    }

    private static BillDraft goodDraft() {
        BillDraft d = new BillDraft();
        d.supplierId = 3;
        d.supplierName = "Mohan Pharma";
        d.invoiceNo = "INV-1";
        d.invoiceDate = TODAY;
        d.lines.add(goodLine());
        d.billNet = new BigDecimal("950");
        return d;
    }

    @Test
    void cleanBillHasNoIssuesAndCanBeSaved() {
        BillDraft d = goodDraft();
        List<Issue> issues = BillChecks.check(d, TODAY);
        assertTrue(issues.isEmpty(), issues.toString());
        assertTrue(BillChecks.canSave(d, issues));
    }

    @Test
    void lineNetIncludesDiscountAndTax() {   // BS-13
        Line l = goodLine();
        l.taxPct = new BigDecimal("17");
        // 10 × 100 = 1000; −5% = 950; +17% = 1111.50
        assertEquals(new BigDecimal("1111.50"), l.net());
        // 11 packs received (bonus 1): 1111.50 / 11
        assertEquals(new BigDecimal("101.05"), l.netCostPerPack());
    }

    @Test
    void discountAndTaxesInRupeesAsOnTheBill() {   // RISEK INJ 120 × 495.55, discount 14,866.50, advance tax 223.00
        Line l = goodLine();
        l.qty = new BigDecimal("120");
        l.tradePrice = new BigDecimal("495.55");
        l.discountPct = null;
        l.discountAmt = new BigDecimal("14866.50");
        l.advanceTaxAmt = new BigDecimal("223");
        assertEquals(new BigDecimal("59466.00"), l.gross());
        assertEquals(new BigDecimal("44822.50"), l.net());
        l.salesTaxAmt = new BigDecimal("100");
        l.furtherTaxAmt = new BigDecimal("10.25");
        assertEquals(new BigDecimal("333.25"), l.taxes());
        assertEquals(new BigDecimal("44932.75"), l.net());
        BillDraft d = goodDraft();
        d.lines.get(0).printedGross = new BigDecimal("1200");       // the bill says 12 packs were charged, 10 were read
        assertTrue(BillChecks.check(d, TODAY).stream().anyMatch(i -> BillDraft.Field.GROSS.equals(i.field)));
    }

    @Test
    void advanceTaxOnTheInvoiceIsPartOfTheTotal() {   // real bill INV# 15902: lines 10,075.88 + 0.5% 236H = 10,126
        BillDraft d = goodDraft();                     // lines 950
        d.billNet = new BigDecimal("954.75");          // + 0.5% advance tax 4.75
        assertFalse(BillChecks.totalsMatch(d));
        d.billExtraCharges = new BigDecimal("4.75");
        List<Issue> issues = BillChecks.check(d, TODAY);
        assertTrue(BillChecks.totalsMatch(d));
        assertTrue(issues.isEmpty(), issues.toString());
        assertEquals(new BigDecimal("954.75"), BillChecks.expectedTotal(d));
    }

    @Test
    void invoiceDiscountComesOffTheTotal() {
        BillDraft d = goodDraft();
        d.billInvoiceDiscount = new BigDecimal("50");
        d.billNet = new BigDecimal("900");
        assertTrue(BillChecks.totalsMatch(d));
    }

    @Test
    void fewerLinesThanTheBillSaysPointsToAMissingPart() {   // real receipt 6133: 36 items, 10 in the photo
        BillDraft d = goodDraft();
        d.billItemCount = 36;
        d.billNet = new BigDecimal("134804");
        List<Issue> issues = BillChecks.check(d, TODAY);
        Issue totals = issues.stream().filter(i -> Field.TOTALS.equals(i.field)).findFirst().orElseThrow();
        assertEquals(Level.RED, totals.level);
        assertTrue(totals.text.contains("36 items") && totals.text.contains("missing"), totals.text);
        assertFalse(BillChecks.canSave(d, issues));
    }

    @Test
    void itemCountDifferentButTotalsMatchIsOnlyYellow() {
        BillDraft d = goodDraft();
        d.billItemCount = 2;
        List<Issue> issues = BillChecks.check(d, TODAY);
        assertEquals(Level.YELLOW, BillChecks.worst(issues, 0, Field.LINE));
        assertTrue(BillChecks.canSave(d, issues));
    }

    @Test
    void sameBillTwiceIsRed() {   // BS-09
        BillDraft d = goodDraft();
        d.duplicateOf = "PUR-000049";
        List<Issue> issues = BillChecks.check(d, TODAY);
        assertEquals(Level.RED, BillChecks.worst(issues, 0, Field.INVOICE_NO));
        assertFalse(BillChecks.canSave(d, issues));
    }

    @Test
    void totalsDifferenceBlocksUntilANoteIsGiven() {   // BS-10
        BillDraft d = goodDraft();
        d.billNet = new BigDecimal("1200");
        List<Issue> issues = BillChecks.check(d, TODAY);
        assertEquals(Level.RED, BillChecks.worst(issues, 0, Field.TOTALS));
        assertFalse(BillChecks.canSave(d, issues));
        d.totalsNote = "Freight Rs 250 on the bill";
        assertTrue(BillChecks.canSave(d, BillChecks.check(d, TODAY)));
        d.billNet = new BigDecimal("950.80");   // rounding is fine
        d.totalsNote = null;
        assertTrue(BillChecks.totalsMatch(d));
    }

    @Test
    void expiredIsRedShortExpiryIsYellow() {   // BS-11
        BillDraft d = goodDraft();
        d.lines.get(0).expiry = LocalDate.of(2026, 11, 30);
        assertEquals(Level.RED, BillChecks.worst(BillChecks.check(d, TODAY), 1, Field.EXPIRY));
        d.lines.get(0).expiry = LocalDate.of(2027, 3, 31);
        List<Issue> issues = BillChecks.check(d, TODAY);
        assertEquals(Level.YELLOW, BillChecks.worst(issues, 1, Field.EXPIRY));
        assertTrue(BillChecks.canSave(d, issues));
    }

    @Test
    void priceJumpIsYellowUntilConfirmed() {   // BS-12
        BillDraft d = goodDraft();
        Line l = d.lines.get(0);
        l.lastPrice = new BigDecimal("83");   // 100 is 20% above
        assertEquals(Level.YELLOW, BillChecks.worst(BillChecks.check(d, TODAY), 1, Field.TRADE_PRICE));
        l.lastPrice = new BigDecimal("90");   // 11%: fine
        assertNull(BillChecks.worst(BillChecks.check(d, TODAY), 1, Field.TRADE_PRICE));
        l.lastPrice = new BigDecimal("83");
        l.confirm(Field.TRADE_PRICE);
        assertNull(BillChecks.worst(BillChecks.check(d, TODAY), 1, Field.TRADE_PRICE));
    }

    @Test
    void missingMrpAndNoMedicineAreRed() {
        BillDraft d = goodDraft();
        Line l = d.lines.get(0);
        l.mrp = null;
        l.salePrice = null;
        assertEquals(Level.RED, BillChecks.worst(BillChecks.check(d, TODAY), 1, Field.MRP));
        l.mrp = new BigDecimal("130");
        l.medicineId = 0;
        l.match = BillDraft.CHECK;
        assertEquals(Level.RED, BillChecks.worst(BillChecks.check(d, TODAY), 1, Field.MEDICINE));
    }

    @Test
    void newMedicineMustBeCheckedBeforeSaving() {   // BS-08
        BillDraft d = goodDraft();
        Line l = d.lines.get(0);
        l.medicineId = 0;
        l.match = BillDraft.NEW;
        l.newName = "NEWMED 10MG TAB";
        l.newPackSize = 10;
        l.newStripsPerPack = 1;
        assertEquals(Level.RED, BillChecks.worst(BillChecks.check(d, TODAY), 1, Field.MEDICINE));
        l.confirm(Field.NEW_MEDICINE);
        assertTrue(BillChecks.canSave(d, BillChecks.check(d, TODAY)));
    }

    @Test
    void unclearValuesAreYellowUntilAPersonConfirms() {   // BS-02
        BillDraft d = goodDraft();
        Line l = d.lines.get(0);
        l.unclear.add(Field.BATCH);
        l.confidence = "low";
        List<Issue> issues = BillChecks.check(d, TODAY);
        assertEquals(Level.YELLOW, BillChecks.worst(issues, 1, Field.BATCH));
        assertEquals(Level.YELLOW, BillChecks.worst(issues, 1, Field.LINE));
        l.confirm(Field.BATCH);
        l.confirm(Field.LINE);
        assertNull(BillChecks.worst(BillChecks.check(d, TODAY), 1));
    }

    @Test
    void sameBatchWithOtherExpiryAsksToCorrect() {
        BillDraft d = goodDraft();
        Line l = d.lines.get(0);
        l.stockBatchExpiry = LocalDate.of(2028, 4, 30);
        assertEquals(Level.YELLOW, BillChecks.worst(BillChecks.check(d, TODAY), 1, Field.EXPIRY));
        l.correctExpiry = true;
        assertNull(BillChecks.worst(BillChecks.check(d, TODAY), 1, Field.EXPIRY));
    }

    @Test
    void lineMathsDifferenceIsYellow() {
        BillDraft d = goodDraft();
        d.lines.get(0).printedNet = new BigDecimal("990");
        assertEquals(Level.YELLOW, BillChecks.worst(BillChecks.check(d, TODAY), 1, Field.NET));
    }

    @Test
    void distributorMustBePickedOrCreated() {   // BS-05
        BillDraft d = goodDraft();
        d.supplierId = 0;
        d.distributorMatch = BillDraft.NEW;
        assertEquals(Level.RED, BillChecks.worst(BillChecks.check(d, TODAY), 0, Field.DISTRIBUTOR));
        d.createDistributor = true;
        d.distributorName = "New Distributors";
        assertNull(BillChecks.worst(BillChecks.check(d, TODAY), 0, Field.DISTRIBUTOR));
    }

    /** Names as a camera reads them: the right medicine is offered, and never a different strength. */
    @Test void misreadNamesStillFindTheMedicine() {
        assertTrue(like("CIPE5TA TABLETS", "CIPESTA TABLETS") >= 0.86, "5 for S");
        assertTrue(like("NEXUMIV 40MG", "NEXUM IV 40MG") >= 0.55);
        assertTrue(like("NEXUM40MG INJ", "NEXUM 40MG INJ") >= 0.86, "space lost");
        assertTrue(like("PANADOL 5OOMG TAB", "PANADOL 500MG TAB") >= 0.86, "O for 0");
        double guessed = like("PANADQL 500MG TAB", "PANADOL 500MG TAB");
        assertTrue(guessed >= 0.55 && guessed < 0.86, "a guessed letter is offered, not chosen: " + guessed);
        assertEquals(0, like("PANADQL 500MG TAB", "PANADOL 650MG TAB"));
        assertTrue(like("FLAGYL 400MG TAB", "PANADOL 400MG TAB") < 0.55);
    }

    private static double like(String bill, String record) {
        return BillNames.score(BillNames.parse(bill), 0, BillNames.parse(record), 0);
    }
}
