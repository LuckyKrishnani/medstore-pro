package com.medstore.service;

import com.medstore.config.AppConfig;
import com.medstore.model.Quotation;

import java.awt.Desktop;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Prints a quotation on A4 portrait, laid out like the hospital invoices: the page opens in the
 * browser and its print window appears (Save as PDF is a choice there).
 *
 * Store name, address, phone, NTN and email come from Settings and print at the top on plain paper.
 * The table heading repeats on every page.
 */
public class QuotationPrintService {

    public static final String KEY_VALID_DAYS     = "quotation.valid_days";
    public static final String KEY_TERMS          = "quotation.terms";
    public static final String KEY_SIGNATORY      = "quotation.signatory";

    public static final String DEFAULT_TERMS =
        "Prices are in PKR per pack.\n" +
        "Prices are valid for {days} days from the date of this quotation.\n" +
        "Supply is subject to stock availability.\n" +
        "Medicines are supplied with batch number and expiry date shown on the bill.\n" +
        "Taxes as per Government rules.";
    /** Name under "For Darshan Drug Agency" at the signature. */
    public static final String DEFAULT_SIGNATORY = "Aneel Kumar";


    /** Opens the print page. {@code settings} are the server settings (quotation terms etc.). */
    public void print(Quotation q, Map<String, String> settings) {
        try {
            File file = Files.createTempFile("quotation_", ".html").toFile();
            Files.writeString(file.toPath(), buildHtml(q, settings, true), StandardCharsets.UTF_8);
            Desktop.getDesktop().browse(file.toURI());
        } catch (Exception e) {
            throw new RuntimeException("Could not open the print page: " + e.getMessage(), e);
        }
    }

    /** Terms as numbered lines, with {days} replaced by the quotation's validity. */
    public static List<String> terms(Map<String, String> settings, int validDays) {
        String t = settings == null ? null : settings.get(KEY_TERMS);
        if (t == null || t.isBlank()) t = DEFAULT_TERMS;
        List<String> out = new ArrayList<>();
        for (String line : t.split("\\R")) {
            String s = line.trim().replaceFirst("^\\d+[.)]\\s*", "");
            if (!s.isEmpty()) out.add(s.replace("{days}", String.valueOf(validDays)));
        }
        return out;
    }

    private static final String INK    = "#111111";
    private static final String ACCENT = "#1f2f54";   // deep navy: store name and rules only
    /** Lines before the terms: faint empty rows make up the rest on a short quotation. */
    private static final int FILL_ROWS = 10;

    /**
     * Clean letter-style layout in Times New Roman: no boxes, only fine rules. The page is always
     * filled: with few lines the rows get more room and the terms and signature sit at the foot
     * of the page. The table heading repeats on every page.
     */
    public String buildHtml(Quotation q, Map<String, String> settings, boolean autoPrint) {
        // Store details: the server settings (shared by every counter), else this PC's copy.
        String name    = pick(settings, "store_name", AppConfig.get("store_name", "Darshan Drug Agency"));
        String address = pick(settings, "store_address", AppConfig.get("store_address", ""));
        String phone   = pick(settings, "store_phone", AppConfig.get("store_phone", ""));
        String ntn     = pick(settings, "gstin", AppConfig.get("store_ntn", ""));
        String email   = AppConfig.get("store_email", "");
        String signatory = settings == null ? null : settings.get(KEY_SIGNATORY);
        if (signatory == null || signatory.isBlank()) signatory = DEFAULT_SIGNATORY;

        int lines = q.items.size();
        // more room per line when there are few, so a short quotation still reads as a full page
        String rowPad  = lines <= 8 ? "11px" : lines <= 16 ? "8px" : "5px";
        String rowFont = lines <= 16 ? "16px" : "15px";

        StringBuilder sb = new StringBuilder(8192);
        sb.append("<!DOCTYPE html><html><head><meta charset='utf-8'><title>Quotation ")
          .append(esc(q.quotationNo)).append("</title><style>");
        sb.append("@page{size:A4 portrait;margin:12mm 14mm;}");
        sb.append("*{box-sizing:border-box;}");
        sb.append("body{margin:0;font-family:'Times New Roman',Times,serif;color:").append(INK).append(";}");
        sb.append(".page{display:flex;flex-direction:column;min-height:272mm;}");
        sb.append("@media screen{body{background:#e9e9e9;} .page{width:210mm;min-height:297mm;margin:12px auto;background:#fff;padding:12mm 14mm;box-shadow:0 2px 10px rgba(0,0,0,.18);}}");
        // letterhead: logo on the left of the store name and contact line, the pair centred
        sb.append(".head{display:flex;align-items:center;justify-content:center;gap:22px;}");
        sb.append(".head .txt{text-align:center;}");
        sb.append(".head img{height:84px;width:auto;}");
        sb.append(".store{font-size:34px;font-weight:700;letter-spacing:3px;text-transform:uppercase;color:").append(ACCENT).append(";}");
        sb.append(".contact{font-size:14px;font-style:italic;margin-top:4px;color:#333;}");
        sb.append(".rule{border:0;border-top:2px solid ").append(ACCENT).append(";margin:10px 0 2px;}");
        sb.append(".rule2{border:0;border-top:0.75px solid ").append(ACCENT).append(";margin:0 0 18px;}");
        // title and details
        sb.append(".title{text-align:center;font-size:26px;letter-spacing:10px;font-variant:small-caps;margin:4px 0 20px;}");
        sb.append(".meta{display:flex;justify-content:space-between;align-items:flex-start;margin-bottom:22px;font-size:16px;}");
        sb.append(".lbl{font-size:12px;letter-spacing:2px;text-transform:uppercase;color:#555;}");
        sb.append(".to .who{font-size:20px;font-weight:700;margin-top:3px;}");
        sb.append(".det{text-align:right;line-height:1.6;} .det b{display:inline-block;min-width:110px;font-weight:400;color:#555;font-size:13px;letter-spacing:1.5px;text-transform:uppercase;}");
        // table: only horizontal rules
        sb.append(".grow{flex:1;}");
        sb.append("table{width:100%;border-collapse:collapse;}");
        sb.append("thead{display:table-header-group;} tr{page-break-inside:avoid;}");
        sb.append("th{font-size:13px;font-weight:700;letter-spacing:2px;text-transform:uppercase;padding:9px 8px;border-top:2px solid ")
          .append(ACCENT).append(";border-bottom:1.5px solid ").append(ACCENT).append(";text-align:left;}");
        sb.append("td{font-size:").append(rowFont).append(";padding:").append(rowPad).append(" 8px;border-bottom:0.75px solid #c8c8c8;}");
        sb.append("tbody tr:last-child td{border-bottom:2px solid ").append(ACCENT).append(";}");
        sb.append(".c{text-align:center;} .r{text-align:right;white-space:nowrap;font-weight:700;} .n{color:#555;}");
        sb.append("tbody tr.blank td{border-bottom:0.75px solid #e4e4e4;}");
        sb.append("tbody tr:last-child td{border-bottom:2px solid ").append(ACCENT).append(";}");
        sb.append(".intro{font-size:16px;font-style:italic;margin:0 0 10px;color:#333;}");
        sb.append(".count{text-align:right;font-size:15px;font-style:italic;margin-top:8px;}");
        // closing at the foot of the page
        sb.append(".closing{display:flex;justify-content:space-between;align-items:flex-end;gap:40px;margin-top:28px;page-break-inside:avoid;}");
        sb.append(".terms{flex:1;font-size:14px;} .terms .lbl{margin-bottom:6px;} .terms ol{margin:0 0 0 18px;padding:0;} .terms li{line-height:1.55;}");
        sb.append(".sign{width:240px;text-align:center;font-size:16px;}");
        sb.append(".sign .line{border-top:1px solid ").append(INK).append(";margin:64px 0 6px;}");
        sb.append(".sign .who{font-size:19px;font-weight:700;font-style:italic;}");
        sb.append("</style></head><body><div class='page'>");

        sb.append("<div class='head'>");
        String logo = resolveLogoUri();
        if (!logo.isEmpty()) sb.append("<img src='").append(logo).append("' alt=''>");
        sb.append("<div class='txt'><div class='store'>").append(esc(name)).append("</div>");
        List<String> bits = new ArrayList<>();
        if (!address.isBlank()) bits.add(esc(address));
        if (!phone.isBlank())   bits.add("Ph: " + esc(phone));
        if (!ntn.isBlank())     bits.add("NTN: " + esc(ntn));
        if (!email.isBlank())   bits.add(esc(email));
        if (!bits.isEmpty()) sb.append("<div class='contact'>").append(String.join(" &nbsp;·&nbsp; ", bits)).append("</div>");
        sb.append("</div></div><hr class='rule'><hr class='rule2'>");

        sb.append("<div class='title'>Quotation</div>");

        sb.append("<div class='meta'><div class='to'><div class='lbl'>Quotation to</div><div class='who'>")
          .append(notBlank(q.customerName) ? esc(Quotation.titleCase(q.customerName)) : "&nbsp;").append("</div></div>");
        sb.append("<div class='det'>");
        sb.append("<div><b>Quotation No.</b> ").append(esc(q.quotationNo)).append("</div>");
        sb.append("<div><b>Date</b> ").append(Quotation.date(q.quotationDate)).append("</div>");
        sb.append("<div><b>Valid Till</b> ").append(Quotation.date(q.validTill())).append("</div>");
        if (notBlank(q.reference)) sb.append("<div><b>Ref.</b> ").append(esc(q.reference)).append("</div>");
        sb.append("</div></div>");

        sb.append("<div class='intro'>We are pleased to quote our best rates for the following medicines:</div>");
        sb.append("<div class='grow'><table><thead><tr><th style='width:52px' class='c'>S.No</th><th>Description</th>")
          .append("<th style='width:130px' class='c'>Pak Size</th><th style='width:140px;text-align:right'>Rate (Rs)</th></tr></thead><tbody>");
        int n = 0;
        for (Quotation.Item it : q.items) {
            n++;
            sb.append("<tr><td class='c n'>").append(n).append("</td><td>").append(esc(Quotation.titleCase(it.medicineName)))
              .append("</td><td class='c'>").append(esc(it.pakSize))
              .append("</td><td class='r'>").append(Quotation.formatPrice(it.price)).append("</td></tr>");
        }
        // faint ruled rows so a short quotation still fills the page
        for (int i = n; i < FILL_ROWS; i++) sb.append("<tr class='blank'><td>&nbsp;</td><td></td><td></td><td></td></tr>");
        sb.append("</tbody></table>");
        sb.append("<div class='count'>Total items quoted: ").append(lines).append("</div></div>");

        sb.append("<div class='closing'><div class='terms'><div class='lbl'>Terms &amp; Conditions</div><ol>");
        for (String t : terms(settings, q.validDays)) sb.append("<li>").append(esc(t)).append("</li>");
        sb.append("</ol></div>");
        sb.append("<div class='sign'><div class='line'></div><div>For ").append(esc(Quotation.titleCase(name))).append("</div>")
          .append("<div class='who'>").append(esc(signatory)).append("</div></div></div>");

        sb.append("</div>");
        if (autoPrint) sb.append("<script>window.addEventListener('load',function(){setTimeout(function(){window.print();},300);});</script>");
        sb.append("</body></html>");
        return sb.toString();
    }

    private static boolean notBlank(String s) { return s != null && !s.isBlank(); }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String pick(Map<String, String> settings, String key, String fallback) {
        String v = settings == null ? null : settings.get(key);
        return v != null && !v.isBlank() ? v.trim() : (fallback == null ? "" : fallback);
    }

    private static String resolveLogoUri() {
        return com.medstore.util.StoreLogo.dataUri();   // the store's own config/logo.png, else the built-in logo
    }
}
