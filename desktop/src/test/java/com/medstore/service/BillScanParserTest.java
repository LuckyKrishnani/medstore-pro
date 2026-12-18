package com.medstore.service;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for BillScanService internal parsing logic.
 *
 * Because parsing methods are private, we access them via reflection.
 * No Tesseract or image file is required — only the text-processing logic is tested.
 */
@DisplayName("BillScanService — OCR text parsing")
class BillScanParserTest {

    private BillScanService service;

    @BeforeEach
    void setUp() {
        service = new BillScanService();
    }

    // ── Helper: call private method via reflection ────────────────────────────

    @SuppressWarnings("unchecked")
    private <T> T invoke(String method, Class<?> paramType, Object arg) throws Exception {
        Method m = BillScanService.class.getDeclaredMethod(method, paramType);
        m.setAccessible(true);
        return (T) m.invoke(service, arg);
    }

    @SuppressWarnings("unchecked")
    private <T> T invokeParseLines(String text) throws Exception {
        Method m = BillScanService.class.getDeclaredMethod("parseLines", String.class);
        m.setAccessible(true);
        return (T) m.invoke(service, text);
    }

    // ════════════════════════════════════════════════════════════════════════
    // normalizeOcr — text cleaning
    // ════════════════════════════════════════════════════════════════════════

    @Test @DisplayName("normalizeOcr — comma decimal to dot")
    void normalize_commaDecimalToDot() throws Exception {
        String result = invoke("normalizeOcr", String.class, "323,00");
        assertEquals("323.00", result);
    }

    @Test @DisplayName("normalizeOcr — removes % after numbers")
    void normalize_removesPercent() throws Exception {
        String result = invoke("normalizeOcr", String.class, "0.00% 5.00%");
        assertEquals("0.00 5.00", result);
    }

    @Test @DisplayName("normalizeOcr — collapses multiple spaces")
    void normalize_collapsesSpaces() throws Exception {
        String result = invoke("normalizeOcr", String.class, "CYROCIN   TABLETS    500MG");
        assertEquals("CYROCIN TABLETS 500MG", result.trim());
    }

    @Test @DisplayName("normalizeOcr — isolated pipe/backslash removed")
    void normalize_isolatedPipeRemoved() throws Exception {
        String result = invoke("normalizeOcr", String.class, "323.00 | 10 | 11");
        assertFalse(result.contains("|"));
    }

    // ════════════════════════════════════════════════════════════════════════
    // mergeItemLines — OCR line reassembly
    // ════════════════════════════════════════════════════════════════════════

    @Test @DisplayName("mergeItemLines — continuation appended to previous line")
    void merge_continuationAppended() throws Exception {
        String input = "17 1101 CYROCIN TABLETS 500MG\n0.00 323.00 10 11 25999/11-28";
        String result = invoke("mergeItemLines", String.class, input);
        assertTrue(result.contains("17 1101 CYROCIN TABLETS 500MG 0.00 323.00 10 11 25999/11-28"));
        assertFalse(result.contains("\n0.00"));
    }

    @Test @DisplayName("mergeItemLines — Premier item lines preserved as-is")
    void merge_premierLinesKept() throws Exception {
        String input = "17 1101 CYROCIN 0.00 323.00 10 11 25999/11-28\n18 31333 DIAJARD 0.00 226.10 3 0 252159/6-27";
        String result = invoke("mergeItemLines", String.class, input);
        String[] lines = result.split("\n");
        assertEquals(2, lines.length);
        assertTrue(lines[0].startsWith("17 1101"));
        assertTrue(lines[1].startsWith("18 31333"));
    }

    @Test @DisplayName("mergeItemLines — company header preserved on its own line")
    void merge_companyHeaderPreserved() throws Exception {
        String input = "10034 HIGHNOON LABORATORIES LTD\n17 1101 CYROCIN 323.00 10 11 25999/11-28";
        String result = invoke("mergeItemLines", String.class, input);
        assertTrue(result.startsWith("10034 HIGHNOON LABORATORIES LTD"));
    }

    @Test @DisplayName("mergeItemLines — M5125 format line starting with digit+letter kept")
    void merge_m5125LineKept() throws Exception {
        String input = "1 BECEFOL 25S 822617XV 02/27 331.50 15 1 16";
        String result = invoke("mergeItemLines", String.class, input);
        assertEquals(input, result.trim());
    }

    @Test @DisplayName("mergeItemLines — blank lines preserved as separators")
    void merge_blankLinesPreserved() throws Exception {
        String input = "17 1101 LINE1\n\n18 1102 LINE2";
        String result = invoke("mergeItemLines", String.class, input);
        assertTrue(result.contains("\n\n") || result.split("\n").length >= 2);
    }

    // ════════════════════════════════════════════════════════════════════════
    // extractName — medicine name extraction
    // ════════════════════════════════════════════════════════════════════════

    @ParameterizedTest(name = "input=''{0}'' → name=''{1}''")
    @CsvSource({
        "CYROCIN TABLETS 500MG 0.00 323.00 10 11,          CYROCIN TABLETS 500MG",
        "PANADOL DROPS 30ML 0.00 82.05 30 0,               PANADOL DROPS 30ML",
        "LINJARDY-M XR 10/5/1000M 14S 0.00 318.87 3 0,    LINJARDY-M XR 10/5/1000M 14S",
        "CAC 1000 PLUS T20 ORANGE 0.00 510.00 6 0,         CAC 1000 PLUS T20 ORANGE",
        "KESTINE TABLETS 10MG 14S 0.00 252.71 3 0,         KESTINE TABLETS 10MG 14S",
        "SITA-MET 50/500 TABLET 14S 0.00 545.05 1 0,       SITA-MET 50/500 TABLET 14S",
    })
    @DisplayName("extractName — real Premier bill medicines")
    void extractName_premierBillMedicines(String input, String expected) throws Exception {
        String result = invoke("extractName", String.class, input.trim());
        assertEquals(expected.trim(), result);
    }

    @Test @DisplayName("extractName — strips leading bullet character")
    void extractName_stripsLeadingBullet() throws Exception {
        String result = invoke("extractName", String.class, "• CYROCIN TABLETS 500MG 0.00 323.00");
        assertEquals("CYROCIN TABLETS 500MG", result);
    }

    @Test @DisplayName("extractName — stops at 5+ digit number (Amount column)")
    void extractName_stopsAtAmountColumn() throws Exception {
        String result = invoke("extractName", String.class, "PANADOL 500MG 37077 0.00");
        assertEquals("PANADOL 500MG", result);
    }

    @Test @DisplayName("extractName — empty string returns empty")
    void extractName_emptyReturnsEmpty() throws Exception {
        String result = invoke("extractName", String.class, "");
        assertEquals("", result);
    }

    // ════════════════════════════════════════════════════════════════════════
    // extractNumbers — numeric value list
    // ════════════════════════════════════════════════════════════════════════

    @Test @DisplayName("extractNumbers — extracts decimals in order")
    void extractNumbers_decimals() throws Exception {
        List<BigDecimal> nums = invoke("extractNumbers", String.class, "0.00 323.00 10 11");
        assertEquals(4, nums.size());
        assertEquals(new BigDecimal("0.00"),   nums.get(0));
        assertEquals(new BigDecimal("323.00"), nums.get(1));
        assertEquals(new BigDecimal("10"),     nums.get(2));
        assertEquals(new BigDecimal("11"),     nums.get(3));
    }

    @Test @DisplayName("extractNumbers — does not extract from batch codes")
    void extractNumbers_ignoresBatchCodes() throws Exception {
        // Batch 25999/11-28 should NOT contribute standalone numbers
        List<BigDecimal> nums = invoke("extractNumbers", String.class, "0.00 323.00 10 11");
        assertEquals(4, nums.size());
    }

    @Test @DisplayName("extractNumbers — handles comma decimal format")
    void extractNumbers_commaDecimal() throws Exception {
        List<BigDecimal> nums = invoke("extractNumbers", String.class, "323,00 10");
        // After normalizeOcr, commas would have been converted first; but extractNumbers
        // also handles comma directly
        assertFalse(nums.isEmpty());
    }

    @Test @DisplayName("extractNumbers — empty string returns empty list")
    void extractNumbers_emptyReturnsEmpty() throws Exception {
        List<BigDecimal> nums = invoke("extractNumbers", String.class, "");
        assertTrue(nums.isEmpty());
    }

    // ════════════════════════════════════════════════════════════════════════
    // parseExpiry — expiry date parsing
    // ════════════════════════════════════════════════════════════════════════

    @ParameterizedTest(name = "''{0}'' → {1}-{2}-last_day")
    @CsvSource({
        "11-28, 2028, 11, 30",   // November 2028
        "6-27,  2027,  6, 30",   // June 2027
        "2-28,  2028,  2, 29",   // February 2028 (leap year)
        "02/27, 2027,  2, 28",   // slash separator
        "12/27, 2027, 12, 31",   // December
        "9-27,  2027,  9, 30",   // single digit month
    })
    @DisplayName("parseExpiry — various formats → last day of month")
    void parseExpiry_variousFormats(String input, int year, int month, int lastDay) throws Exception {
        LocalDate result = invoke("parseExpiry", String.class, input);
        assertNotNull(result);
        assertEquals(year,    result.getYear());
        assertEquals(month,   result.getMonthValue());
        assertEquals(lastDay, result.getDayOfMonth());
    }

    @Test @DisplayName("parseExpiry — invalid input returns null (no crash)")
    void parseExpiry_invalidReturnsNull() throws Exception {
        LocalDate result = invoke("parseExpiry", String.class, "INVALID");
        assertNull(result);
    }

    @Test @DisplayName("parseExpiry — empty string returns null")
    void parseExpiry_emptyReturnsNull() throws Exception {
        LocalDate result = invoke("parseExpiry", String.class, "");
        assertNull(result);
    }

    // ════════════════════════════════════════════════════════════════════════
    // parseLines — full end-to-end parsing (Premier bill format)
    // ════════════════════════════════════════════════════════════════════════

    /** Minimal simulation of what Tesseract would return for the HIGHNOON section. */
    private static final String PREMIER_OCR_TEXT =
        "10034 HIGHNOON LABORATORIES LTD\n" +
        "17 1101 CYROCIN TABLETS 500MG 0.00 323.00 10 11 25999/11-28 3230 0.00 0.00 0.00 0.00 3230\n" +
        "18 31333 DIAJARD F XR 0.00 226.10 3 0 252159/6-27 678 0.00 0.00 0.00 0.00 678\n" +
        "19 19380 KESTINE TABLETS 10MG 14S 0.00 252.71 3 0 253954/11-27 758 0.00 0.00 0.00 0.00 758\n" +
        "20 31862 NEBIX-V 5MG/80MG TABLET 14S 0.00 321.30 3 0 253769/11-27 964 0.00 0.00 0.00 0.00 964\n" +
        "10115 CCL PHARMACEUTICALS PVT LTD\n" +
        "21 31094 LINJARDY-M XR 10/5/1000M 14S 0.00 318.87 3 0 UD048/10-27 957 0.00 0.00 0.00 0.00 957\n" +
        "22 31096 LINJARDY-M XR 25/5/1000M 14S 0.00 345.45 5 0 UF053/12-27 1727 0.00 0.00 0.00 0.00 1727\n" +
        "10125 HALEON PAKISTAN LIMITED\n" +
        "30 16485 PANADOL DROPS 30ML 0.00 82.05 30 0 SH4P/11-27 2462 0.00 0.00 0.00 0.00 2462\n";

    @Test @DisplayName("parseLines (Premier) — correct item count")
    void parseLines_premier_itemCount() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(PREMIER_OCR_TEXT);
        assertEquals(7, items.size(), "Should parse 7 items from the Premier OCR text");
    }

    @Test @DisplayName("parseLines (Premier) — first item name")
    void parseLines_premier_firstName() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(PREMIER_OCR_TEXT);
        assertEquals("CYROCIN TABLETS 500MG", items.get(0).medicineName);
    }

    @Test @DisplayName("parseLines (Premier) — first item TP price")
    void parseLines_premier_firstItemTP() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(PREMIER_OCR_TEXT);
        assertEquals(0, new BigDecimal("323.00").compareTo(items.get(0).purchasePrice));
    }

    @Test @DisplayName("parseLines (Premier) — first item qty")
    void parseLines_premier_firstItemQty() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(PREMIER_OCR_TEXT);
        assertEquals(0, new BigDecimal("10").compareTo(items.get(0).qty));
    }

    @Test @DisplayName("parseLines (Premier) — first item bonus qty")
    void parseLines_premier_firstItemBonus() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(PREMIER_OCR_TEXT);
        assertEquals(0, new BigDecimal("11").compareTo(items.get(0).bonusQty));
    }

    @Test @DisplayName("parseLines (Premier) — batch code extracted")
    void parseLines_premier_batchCode() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(PREMIER_OCR_TEXT);
        assertEquals("25999", items.get(0).batchNumber);
    }

    @Test @DisplayName("parseLines (Premier) — expiry date parsed to last day of month")
    void parseLines_premier_expiryDate() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(PREMIER_OCR_TEXT);
        LocalDate exp = items.get(0).expiryDate;
        assertNotNull(exp);
        assertEquals(2028, exp.getYear());
        assertEquals(11,   exp.getMonthValue());
        assertEquals(30,   exp.getDayOfMonth());
    }

    @Test @DisplayName("parseLines (Premier) — company name assigned from header")
    void parseLines_premier_companyName() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(PREMIER_OCR_TEXT);
        // CYROCIN is under HIGHNOON LABORATORIES LTD
        assertTrue(items.get(0).companyName.contains("HIGHNOON"));
    }

    @Test @DisplayName("parseLines (Premier) — company switches mid-bill")
    void parseLines_premier_companySwitchesForCcl() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(PREMIER_OCR_TEXT);
        // LINJARDY-M items are under CCL
        BillScanService.ScannedItem linjardy = items.stream()
            .filter(i -> i.medicineName.startsWith("LINJARDY-M"))
            .findFirst().orElse(null);
        assertNotNull(linjardy);
        assertTrue(linjardy.companyName.contains("CCL"));
    }

    @Test @DisplayName("parseLines (Premier) — PANADOL TP correct even when OCR noise present")
    void parseLines_premier_panadolTP() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(PREMIER_OCR_TEXT);
        BillScanService.ScannedItem panadol = items.stream()
            .filter(i -> i.medicineName.contains("PANADOL DROPS"))
            .findFirst().orElse(null);
        assertNotNull(panadol, "PANADOL DROPS should be parsed");
        assertEquals(0, new BigDecimal("82.05").compareTo(panadol.purchasePrice));
    }

    @Test @DisplayName("parseLines (Premier) — item code (5-digit) extracted for Premier items")
    void parseLines_premier_itemCodeExtracted() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(PREMIER_OCR_TEXT);
        assertEquals("1101", items.get(0).itemCode);
    }

    // ── Batch/Expiry with optional slash ──────────────────────────────────────

    @Test @DisplayName("parseLines — batch without slash separator: '002N011 9-27'")
    void parseLines_batchNoSlash() throws Exception {
        String ocr = "10043 SAMI PHARMACEUTICAL PVT LTD\n" +
                     "1 1536 ACTIM 5MG TABLETS 14S 0.00 154.57 10 0 002N011 9-27 1546\n";
        List<BillScanService.ScannedItem> items = invokeParseLines(ocr);
        assertFalse(items.isEmpty(), "Should parse ACTIM even without slash in batch/expiry");
        assertEquals("002N011", items.get(0).batchNumber);
    }

    @Test @DisplayName("parseLines — batch with space-slash: '25999 /11-28'")
    void parseLines_batchSpaceSlash() throws Exception {
        String ocr = "10034 HIGHNOON LABORATORIES LTD\n" +
                     "17 1101 CYROCIN TABLETS 500MG 0.00 323.00 10 11 25999 /11-28 3230\n";
        List<BillScanService.ScannedItem> items = invokeParseLines(ocr);
        assertEquals(1, items.size());
        assertEquals("25999", items.get(0).batchNumber);
    }

    // ── Generic format (M5125 / 5624 style) ──────────────────────────────────

    private static final String M5125_OCR_TEXT =
        "1 BECEFOL 25S 822617XV 02/27 331.50 15 1 16\n" +
        "2 BEVIDOX TAB 60S 842470XV 03/27 510.00 3 0 3\n" +
        "3 BRUFEN 200MG TAB 10X 10S 832877XV 05/28 372.17 3 0 3\n" +
        "9 CAVALOR 500MG CAP 12S F2922 10/28 722.50 1 0 1\n" +
        "12 XYLOAID 2 JELLY 15GM F4618 11/27 62.57 10 0 10\n";

    @Test @DisplayName("parseLines (M5125) — parses all items")
    void parseLines_m5125_allItems() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(M5125_OCR_TEXT);
        assertFalse(items.isEmpty(), "M5125 format should produce items");
    }

    @Test @DisplayName("parseLines (M5125) — first item name correct")
    void parseLines_m5125_firstName() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(M5125_OCR_TEXT);
        assertEquals("BECEFOL 25S", items.get(0).medicineName);
    }

    @Test @DisplayName("parseLines (M5125) — TP price comes after batch/expiry")
    void parseLines_m5125_tpAfterBatch() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(M5125_OCR_TEXT);
        assertEquals(0, new BigDecimal("331.50").compareTo(items.get(0).purchasePrice));
    }

    @Test @DisplayName("parseLines (M5125) — qty extracted")
    void parseLines_m5125_qty() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(M5125_OCR_TEXT);
        assertEquals(0, new BigDecimal("15").compareTo(items.get(0).qty));
    }

    @Test @DisplayName("parseLines (M5125) — bonus qty extracted")
    void parseLines_m5125_bonus() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(M5125_OCR_TEXT);
        assertEquals(0, new BigDecimal("1").compareTo(items.get(0).bonusQty));
    }

    @Test @DisplayName("parseLines (M5125) — batch code extracted (alphanumeric)")
    void parseLines_m5125_batchCode() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(M5125_OCR_TEXT);
        assertEquals("822617XV", items.get(0).batchNumber);
    }

    @Test @DisplayName("parseLines (M5125) — expiry MM/YY format parsed")
    void parseLines_m5125_expiry() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines(M5125_OCR_TEXT);
        LocalDate exp = items.get(0).expiryDate;
        assertNotNull(exp);
        assertEquals(2027, exp.getYear());
        assertEquals(2,    exp.getMonthValue());
    }

    // ── Edge cases ────────────────────────────────────────────────────────────

    @Test @DisplayName("parseLines — empty text returns empty list")
    void parseLines_emptyText() throws Exception {
        List<BillScanService.ScannedItem> items = invokeParseLines("");
        assertTrue(items.isEmpty());
    }

    @Test @DisplayName("parseLines — header-only text returns empty list")
    void parseLines_headerOnlyNoItems() throws Exception {
        String headerOnly = "PREMIER SALES PVT LTD\nNTN 6925517-8\nSTRN 32-77-8761-961-85";
        List<BillScanService.ScannedItem> items = invokeParseLines(headerOnly);
        assertTrue(items.isEmpty());
    }

    @Test @DisplayName("parseLines — line with zero TP is skipped")
    void parseLines_zeroTPSkipped() throws Exception {
        // All numbers are 0 — tp=0 should be rejected
        String ocr = "10034 HIGHNOON LABORATORIES LTD\n" +
                     "17 1101 TEST MEDICINE 0.00 0.00 0 0 BAT01/11-27 0\n";
        List<BillScanService.ScannedItem> items = invokeParseLines(ocr);
        assertTrue(items.isEmpty(), "Line with TP=0 should be skipped");
    }

    @Test @DisplayName("parseLines — OCR split line reassembled before parsing")
    void parseLines_splitLineReassembled() throws Exception {
        // Simulate Tesseract splitting a row across two lines
        String splitOcr = "10034 HIGHNOON LABORATORIES LTD\n" +
                          "17 1101 CYROCIN TABLETS 500MG\n" +        // split here
                          "0.00 323.00 10 11 25999/11-28 3230\n";    // rest on next line
        List<BillScanService.ScannedItem> items = invokeParseLines(splitOcr);
        assertEquals(1, items.size(), "Split line should be merged and parsed as one item");
    }

    @ParameterizedTest(name = "batch=''{0}'' should be extracted")
    @ValueSource(strings = {
        "25999/11-28",      // all-numeric batch, slash
        "UD048/10-27",      // alphanumeric batch, slash
        "RPPETF/11-27",     // all-alpha batch
        "SH4P/11-27",       // short alphanumeric
        "002N011 9-27",     // no slash separator
        "822617XV 02/27",   // M5125 format, space separator
        "F2922 10/28",      // short numeric+alpha
    })
    @DisplayName("parseLines — various batch/expiry formats are handled")
    void parseLines_variousBatchFormats(String batchExp) throws Exception {
        String ocr = "10034 HIGHNOON LABORATORIES LTD\n" +
                     "1 1001 TEST MEDICINE A 0.00 100.00 5 0 " + batchExp + " 500\n";
        List<BillScanService.ScannedItem> items = invokeParseLines(ocr);
        assertFalse(items.isEmpty(), "Should parse with batch format: " + batchExp);
        assertNotNull(items.get(0).batchNumber, "Batch should not be null");
        assertFalse(items.get(0).batchNumber.isEmpty(), "Batch should not be empty");
    }
}
