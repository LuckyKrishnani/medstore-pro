package com.medstore.service;

import com.medstore.config.AppConfig;
import com.medstore.model.HospitalInvoice;
import com.medstore.model.HospitalInvoiceItem;

import java.awt.Desktop;
import java.io.File;
import java.io.FileWriter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

public class HospitalPrintService {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("d/M/yyyy");
    private static final int MIN_ITEM_ROWS = 8;

    /** Item table columns and their widths (relative; printed as % so the filler lines match). */
    private static final String[] COLS = {"S.NO", "DESCRIPTION", "PAK SIZE", "MFG COMP", "BATCH NO", "MFG DATE", "EXP DATE", "QTY", "RATE", "AMOUNT"};
    private static final int[] COL_PX = {43, 230, 64, 94, 88, 70, 70, 52, 70, 102};
    /** The invoice's optional column (HospitalInvoice.PAK_SIZE …) behind each of COLS; null = always printed. */
    private static final String[] COL_KEY = {null, null, HospitalInvoice.PAK_SIZE, HospitalInvoice.MFG_COMP,
            HospitalInvoice.BATCH_NO, HospitalInvoice.MFG_DATE, HospitalInvoice.EXP_DATE, null, null, null};
    private static final int DESC = 1;

    /** Indexes into COLS of the columns this invoice prints. */
    static int[] printedColumns(HospitalInvoice inv) {
        return java.util.stream.IntStream.range(0, COLS.length)
                .filter(c -> COL_KEY[c] == null || inv.shows(COL_KEY[c])).toArray();
    }

    /** Width of each printed column in %; the description also takes the width of the columns left off. */
    static double[] widths(int[] printed) {
        int total = 0;
        for (int w : COL_PX) total += w;
        int hidden = total;
        for (int c : printed) hidden -= COL_PX[c];
        double[] out = new double[printed.length];
        for (int i = 0; i < printed.length; i++) {
            int px = COL_PX[printed[i]] + (printed[i] == DESC ? hidden : 0);
            out[i] = Math.round(px * 10000.0 / total) / 100.0;
        }
        return out;
    }

    public void printInvoice(HospitalInvoice inv) {
        try {
            String html = buildHtml(inv);
            File file = Files.createTempFile("invoice_", ".html").toFile();
            try (FileWriter fw = new FileWriter(file)) {
                fw.write(html);
            }
            Desktop.getDesktop().browse(file.toURI());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    String buildHtml(HospitalInvoice inv) {

        boolean letterhead = Boolean.parseBoolean(AppConfig.get("print_on_letterhead", "false"));

        String name = AppConfig.get("store_name", "DARSHAN DRUG AGENCY");
        String address = AppConfig.get("store_address", "");
        String ntn = inv.getStoreNtn() != null ? inv.getStoreNtn() : AppConfig.get("store_ntn", "");
        String phone = AppConfig.get("store_phone", "");
        String email = AppConfig.get("store_email", "");

        BigDecimal sub = val(inv.getSubTotal());
        BigDecimal dRate = val(inv.getDiscountRate());
        BigDecimal dAmt = val(inv.getDiscountAmount());
        BigDecimal tRate = val(inv.getTaxRate());
        BigDecimal tAmt = val(inv.getTaxAmount());
        BigDecimal total = val(inv.getTotalAmount());
        List<HospitalInvoiceItem> items = inv.getItems() == null ? List.of() : inv.getItems();
        String logoUri = resolveLogoUri();

        // When printing on pre-printed letterhead paper the top/bottom padding
        // must match the height of the pre-printed header/footer on the paper.
        // These are configurable from Settings → Printer Settings.
        String topMm    = AppConfig.get("letterhead.top.mm",    "68");
        String bottomMm = AppConfig.get("letterhead.bottom.mm", "40");
        // Totals at the bottom: the item table fills the page and the totals sit in the bottom-right
        // corner, on the bottom line (letterhead: its bottom margin; plain paper: plain.bottom.mm)
        boolean bottom = Boolean.parseBoolean(AppConfig.get("print.totals_at_bottom", "true"));
        String plainBottomMm = AppConfig.get("plain.bottom.mm", "7");
        String pagePadding      = letterhead ? topMm + "mm 8mm " + bottomMm + "mm" : "9mm 8mm " + plainBottomMm + "mm";
        String pagePaddingPrint = letterhead ? topMm + "mm 8mm " + bottomMm + "mm" : "8mm 8mm " + plainBottomMm + "mm";

        StringBuilder sb = new StringBuilder();

        sb.append("<html><head><style>");

        // Screen-mode page padding — mirrors the @media print rule so preview
        // shows exactly where content will land on the pre-printed letterhead.
        sb.append("body{margin:0;padding:0;background:#f0f0f0;}");
        sb.append(".page{box-sizing:border-box;width:210mm;min-height:297mm;margin:0 auto;background:#fff;padding:").append(pagePadding).append(";}");
        sb.append(".meta{display:flex;justify-content:space-between;margin-bottom:4px;}");
        sb.append(".bill-box{flex:1;font-size:13px;}");
        sb.append(".meta-title{font-weight:900;font-size:13px;text-transform:uppercase;margin-bottom:3px;color:#1f2f54;}");
        sb.append(".meta-body{font-weight:700;font-size:13px;color:#1f2f54;}");
        sb.append(".inv-box .row{display:flex;gap:6px;font-size:13px;line-height:1.35;}");
        sb.append(".inv-box .k{width:88px;font-weight:800;}");
        sb.append(".inv-box .v{font-weight:700;}");
        sb.append("table{width:100%;border-collapse:collapse;color:#1f2f54;}");
        sb.append(".items{border:2px solid #354b78;}");
        sb.append(".items th,.items td{border:2px solid #354b78;padding:2px 4px;font-size:10px;}");
        sb.append(".items th{text-align:center;font-weight:800;background:#ffffff;}");
        sb.append(".center{text-align:center;}");
        sb.append(".right{text-align:right;}");
        sb.append(".desc{text-transform:uppercase;}");
        sb.append(".items tbody tr{height:18px;}");
        sb.append(".summary{display:grid;grid-template-columns:1fr 252px;}");
        sb.append(".words{border:2px solid #354b78;border-top:0;padding:5px 8px;min-height:60px;}");
        sb.append(".words .t{font-size:12px;font-weight:800;text-transform:uppercase;margin-bottom:4px;}");
        sb.append(".words .v{font-size:11px;font-weight:700;text-transform:uppercase;line-height:1.35;}");
        sb.append(".totals{border-left:2px solid #354b78;border-right:2px solid #354b78;border-bottom:2px solid #354b78;}");
        sb.append(".totals td{border-top:2px solid #354b78;padding:3px 6px;font-size:12px;font-weight:800;}");
        sb.append(".totals .label{text-transform:uppercase;}");
        sb.append(".totals .total-row td{font-size:20px;font-weight:900;letter-spacing:0.2px;}");
        sb.append(".lower{display:grid;grid-template-columns:1fr 252px;}");
        sb.append(".lower-left{border-left:2px solid #354b78;border-bottom:2px solid #354b78;}");
        sb.append(".signature-box{border:2px solid #354b78;border-top:0;min-height:70px;padding:8px;position:relative;}");
        sb.append(".signature-top{font-weight:800;font-size:12px;text-transform:uppercase;}");
        sb.append(".signature-name{position:absolute;left:8px;right:8px;bottom:8px;text-align:center;font-style:italic;font-weight:800;font-size:12px;text-transform:uppercase;}");
        sb.append(".footer{margin-top:12px;}");
        sb.append(".lh{display:flex;align-items:center;justify-content:center;gap:16px;padding-bottom:8px;margin-bottom:10px;border-bottom:3px double #354b78;}");
        sb.append(".lh img{height:64px;width:auto;} .lh-txt{text-align:center;}");
        sb.append(".lh-name{font-size:26px;font-weight:800;letter-spacing:2px;text-transform:uppercase;color:#1f2f54;}");
        sb.append(".lh-contact{font-size:11px;color:#333;margin-top:3px;}");
        sb.append(".contact{display:flex;gap:14px;justify-content:space-between;font-size:10px;font-weight:700;padding-top:6px;text-transform:none;color:#1f2f54;}");
        sb.append(".contact span{white-space:nowrap;}");
        if (bottom) {
            // One A4 column: the table area grows, the last block sits on the bottom line
            sb.append(".page{display:flex;flex-direction:column;min-height:296.5mm;}");
            sb.append(".items{table-layout:fixed;}");
            sb.append(".items-fill{flex:1 1 auto;}");
            sb.append(".items tr.fill td{height:0;padding:0;}");
            sb.append(".end{display:grid;grid-template-columns:1fr 252px;break-inside:avoid;page-break-inside:avoid;}");
            sb.append(".end-left{display:flex;flex-direction:column;}");
            sb.append(".end-left .words{flex:1 1 auto;}");
            sb.append(".end .signature-box,.end .words{border-right:0;}");
            sb.append(".end .totals{height:100%;}");
            sb.append(".footer{margin-top:6px;}");
        }
        if (bottom) {
            // Every printed page keeps the top and bottom lines (a long bill goes on to page 2 below the letterhead header)
            String t = letterhead ? topMm : "9", b = letterhead ? bottomMm : plainBottomMm;
            sb.append("@media print{body{background:#fff;} .page{margin:0;padding:0 8mm;min-height:calc(296.5mm - ").append(t).append("mm - ").append(b)
              .append("mm);} @page{size:A4 portrait;margin:").append(t).append("mm 0 ").append(b).append("mm 0;}}");
        } else {
            sb.append("@media print{body{background:#fff;} .page{margin:0;padding:").append(pagePaddingPrint).append(";} @page{size:A4 portrait;margin:0;}}");
        }

        sb.append("</style></head><body>");

        sb.append("<div class='page'>");

        // HEADER — logo and store details on plain paper; left out on pre-printed letterhead
        if (!letterhead) {
            sb.append("<div class='lh'>");
            if (!logoUri.isEmpty()) sb.append("<img src='").append(logoUri).append("' alt=''>");
            sb.append("<div class='lh-txt'><div class='lh-name'>").append(esc(name)).append("</div>");
            sb.append("</div></div>");   // phone, email and address are in the footer, the NTN with the invoice details
        }

        // BILL + INVOICE
        sb.append("<div class='meta'>");

        sb.append("<div class='bill-box'>");
        sb.append("<div class='meta-title'>Bill To :</div>");
        sb.append("<div class='meta-body'>");
        sb.append(esc(inv.getCustomerName())).append("<br>");
        sb.append(esc(inv.getCustomerAddress()));
        if (inv.getCustomerNtn() != null && !inv.getCustomerNtn().isBlank())
            sb.append("<br>NTN: ").append(esc(inv.getCustomerNtn()));
        sb.append("</div>");
        sb.append("</div>");

        sb.append("<div class='inv-box'>");
        sb.append("<div class='meta-title' style='font-style:normal;'>INVOICE DETAILS:</div>");
        sb.append("<div class='row'><span class='k'>Invoice #</span><span class='v'>")
            .append(esc(inv.getInvoiceNumber())).append("</span></div>");
        sb.append("<div class='row'><span class='k'>Dated #</span><span class='v'>")
            .append(inv.getInvoiceDate() == null ? "" : inv.getInvoiceDate().format(DATE_FMT)).append("</span></div>");
        sb.append("<div class='row'><span class='k'>Ref #</span><span class='v'>")
            .append(esc(nvl(inv.getRefNumber()))).append("</span></div>");
        if (ntn != null && !ntn.isBlank())      // on letterhead paper too
            sb.append("<div class='row'><span class='k'>NTN #</span><span class='v'>").append(esc(ntn)).append("</span></div>");
        if (inv.getChallanNo() != null && !inv.getChallanNo().isBlank())
            sb.append("<div class='row'><span class='k'>Challan #</span><span class='v'>").append(esc(inv.getChallanNo())).append("</span></div>");
        if (inv.getGrnNo() != null && !inv.getGrnNo().isBlank())
            sb.append("<div class='row'><span class='k'>GRN #</span><span class='v'>").append(esc(inv.getGrnNo())).append("</span></div>");
        sb.append("</div>");

        sb.append("</div>");

        // TABLE
        int[] printed = printedColumns(inv);
        double[] widths = widths(printed);
        sb.append("<table class='items'>");
        sb.append("<thead><tr>");
        for (int i = 0; i < printed.length; i++) {
            sb.append("<th style='width:").append(widths[i]).append("%;'>").append(COLS[printed[i]]).append("</th>");
        }
        sb.append("</tr></thead><tbody>");

        int i = 1;
        for (HospitalInvoiceItem item : items) {
            String[] cell = {
                "<td class='center'>" + (i++) + "</td>",
                "<td class='desc'>" + esc(item.getDescription()) + "</td>",
                "<td class='center'>" + esc(nvl(item.getPakSize())) + "</td>",
                "<td class='center'>" + esc(nvl(item.getMfgComp())) + "</td>",
                "<td class='center'>" + esc(nvl(item.getBatchNo())) + "</td>",
                "<td class='center'>" + esc(nvl(item.getMfgDate())) + "</td>",
                "<td class='center'>" + esc(nvl(item.getExpDate())) + "</td>",
                "<td class='center'>" + fmtQty(item.getQty()) + "</td>",
                "<td class='right'>" + fmtMoney(item.getRate()) + "</td>",
                "<td class='right'>" + fmtMoney(item.calcAmount()) + "</td>"};
            sb.append("<tr>");
            for (int c : printed) sb.append(cell[c]);
            sb.append("</tr>");
        }
        for (int filler = items.size(); !bottom && filler < MIN_ITEM_ROWS; filler++) {
            sb.append("<tr>");
            sb.append("<td>&nbsp;</td>").append("<td></td>".repeat(printed.length - 1));
            sb.append("</tr>");
        }

        if (bottom) sb.append("<tr class='fill'>").append("<td></td>".repeat(printed.length)).append("</tr>");
        sb.append("</tbody></table>");

        String totalsTable = "<table class='totals'>"
            + "<tr><td class='label'>SUB TOTAL</td><td class='right'>" + fmtMoney(sub) + "</td></tr>"
            + "<tr><td class='label'>DIS RATE</td><td class='right'>" + fmtPercent(dRate) + "</td></tr>"
            + "<tr><td class='label'>DISCOUNT</td><td class='right'>" + fmtMoney(dAmt) + "</td></tr>"
            + "<tr><td class='label'>TAX RATE</td><td class='right'>" + fmtPercent(tRate) + "</td></tr>"
            + "<tr><td class='label'>TAX</td><td class='right'>" + fmtMoney(tAmt) + "</td></tr>"
            + "<tr class='total-row'><td class='label'>TOTAL</td><td class='right'>" + fmtMoney(total) + "</td></tr>"
            + "</table>";
        String words = "<div class='words'><div class='t'>AMOUNT IN WORDS</div><div class='v'>"
            + esc(amountInWords(total)) + "</div></div>";
        String signature = "<div class='signature-box'><div class='signature-top'>FOR,</div>"
            + "<div class='signature-name'>M/S " + esc(name) + "</div></div>";

        if (bottom) {
            // Free space below the lines: the table's last (empty) row is stretched over it on load,
            // so the column lines carry on down to the last block however few lines there are
            sb.append("<div class='items-fill'></div>");
            // Last block on the bottom line: words and signature on the left, totals in the bottom-right corner
            sb.append("<div class='end'><div class='end-left'>").append(words).append(signature).append("</div>")
              .append(totalsTable).append("</div>");
        } else {
            sb.append("<div class='summary'>").append(words).append(totalsTable).append("</div>");
            sb.append("<div class='lower'><div class='lower-left'></div>").append(signature).append("</div>");
        }

        // FOOTER — skipped when printing on pre-printed letterhead paper
        if (!letterhead) {
            sb.append("<div class='footer'>");
            sb.append("<div class='line'></div>");
            sb.append("<div class='contact'>");
            if (!phone.isBlank()) {
                sb.append("<span>").append(esc(phone)).append("</span>");
            }
            if (!email.isBlank()) {
                sb.append("<span>").append(esc(email)).append("</span>");
            }
            if (!address.isBlank()) {
                sb.append("<span>").append(esc(address)).append("</span>");
            }
            sb.append("</div>");
            sb.append("</div>");
        }

        sb.append("</div>");
        if (bottom) {
            // Moves the free space into the table's last row (the page keeps its height)
            sb.append("<script>function fit(){var s=document.querySelector('.items-fill'),c=document.querySelectorAll('tr.fill td');")
              .append("if(!s||!c.length)return;var h=s.getBoundingClientRect().height;if(h<1)return;")
              .append("var cur=c[0].getBoundingClientRect().height;c.forEach(function(t){t.style.height=(cur+h)+'px';});}")
              .append("window.addEventListener('load',fit);window.addEventListener('beforeprint',fit);</script>");
        }
        sb.append("</body></html>");

        return sb.toString();
    }

    private BigDecimal val(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private String nvl(String s) {
        return s == null ? "" : s;
    }

    private String fmtMoney(BigDecimal v) {
        return String.format(Locale.US, "%,.2f", val(v).setScale(2, RoundingMode.HALF_UP));
    }

    private String fmtPercent(BigDecimal v) {
        return String.format(Locale.US, "%s%%", val(v).stripTrailingZeros().toPlainString());
    }

    private String fmtQty(BigDecimal v) {
        if (v == null) return "";
        BigDecimal normalized = v.stripTrailingZeros();
        return normalized.scale() <= 0 ? normalized.toPlainString() : normalized.toPlainString();
    }

    private String esc(String s) {
        String in = s == null ? "" : s;
        return in
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&#39;");
    }

    private String resolveLogoUri() {
        return com.medstore.util.StoreLogo.dataUri();   // the store's own config/logo.png, else the built-in logo
    }

    // ── Amount in words (Pakistani: crore / lakh / thousand) ──────────────
    private static final String[] ONES = {
        "", "ONE", "TWO", "THREE", "FOUR", "FIVE", "SIX", "SEVEN", "EIGHT", "NINE",
        "TEN", "ELEVEN", "TWELVE", "THIRTEEN", "FOURTEEN", "FIFTEEN",
        "SIXTEEN", "SEVENTEEN", "EIGHTEEN", "NINETEEN"
    };
    private static final String[] TENS = {
        "", "", "TWENTY", "THIRTY", "FORTY", "FIFTY",
        "SIXTY", "SEVENTY", "EIGHTY", "NINETY"
    };

    private String amountInWords(BigDecimal amount) {
        if (amount == null) amount = BigDecimal.ZERO;
        long paisa  = amount.multiply(BigDecimal.valueOf(100))
                            .setScale(0, RoundingMode.HALF_UP).longValue();
        long rupees = paisa / 100;
        int  cents  = (int)(paisa % 100);

        if (rupees == 0 && cents == 0) return "ZERO RUPEES ONLY";

        StringBuilder sb = new StringBuilder();
        if (rupees > 0) {
            sb.append(convertPk(rupees)).append(" RUPEE").append(rupees == 1 ? "" : "S");
        }
        if (cents > 0) {
            if (sb.length() > 0) sb.append(" AND ");
            sb.append(convertBelow100(cents)).append(" PAISA");
        }
        sb.append(" ONLY");
        return sb.toString();
    }

    /** Converts a non-negative long to words using Pakistani groupings. */
    private String convertPk(long n) {
        if (n == 0) return "";
        StringBuilder out = new StringBuilder();

        long crore = n / 10_000_000L;
        n %= 10_000_000L;
        long lakh  = n / 100_000L;
        n %= 100_000L;
        long thousand = n / 1_000L;
        n %= 1_000L;
        long hundred  = n / 100L;
        long rest     = n % 100L;

        if (crore > 0) {
            out.append(convertPk(crore)).append(" CRORE ");
        }
        if (lakh > 0) {
            out.append(convertBelow100((int) lakh)).append(" LAKH ");
        }
        if (thousand > 0) {
            out.append(convertBelow100((int) thousand)).append(" THOUSAND ");
        }
        if (hundred > 0) {
            out.append(ONES[(int) hundred]).append(" HUNDRED ");
        }
        if (rest > 0) {
            out.append(convertBelow100((int) rest)).append(" ");
        }
        return out.toString().trim();
    }

    private String convertBelow100(int n) {
        if (n < 20) return ONES[n];
        return (TENS[n / 10] + (n % 10 != 0 ? " " + ONES[n % 10] : "")).trim();
    }
}
