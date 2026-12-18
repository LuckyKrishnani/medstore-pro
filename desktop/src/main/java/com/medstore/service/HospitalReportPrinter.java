package com.medstore.service;

import com.medstore.config.AppConfig;
import com.medstore.model.HospitalAgeingRow;
import com.medstore.model.HospitalAllocation;
import com.medstore.model.HospitalCustomer;
import com.medstore.model.HospitalInvoice;
import com.medstore.model.HospitalLedgerMath;
import com.medstore.model.HospitalStatementLine;

import java.awt.Desktop;
import java.io.File;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Printable hospital reports (statement of account, ageing, tax / deductions, chase lists).
 * Each is written as an HTML page and opened in the browser, like the hospital invoice, to print or save as PDF.
 */
public class HospitalReportPrinter {

    private static final DateTimeFormatter D = DateTimeFormatter.ofPattern("dd-MMM-yyyy");

    /** Statement of account to take to the hospital's accounts office. */
    public void statement(HospitalCustomer h, LocalDate from, LocalDate to, List<HospitalStatementLine> lines) {
        StringBuilder b = head("Statement of Account");
        b.append("<div class='meta'><div><b>To:</b> ").append(esc(h.getName())).append("<br>")
         .append(esc(nz(h.getAddress()))).append(h.getCity() != null ? ", " + esc(h.getCity()) : "")
         .append(h.getNtn() != null && !h.getNtn().isBlank() ? "<br>NTN " + esc(h.getNtn()) : "")
         .append("</div><div><b>Period:</b> ").append(from.format(D)).append(" to ").append(to.format(D))
         .append("<br><b>Credit terms:</b> ").append(h.getCreditDays()).append(" days</div></div>");
        b.append("<table><tr><th>Date</th><th>Reference</th><th>Particulars</th><th class='r'>Debit</th>")
         .append("<th class='r'>Credit</th><th class='r'>Balance</th></tr>");
        BigDecimal dr = BigDecimal.ZERO, cr = BigDecimal.ZERO;
        for (HospitalStatementLine l : lines) {
            boolean edge = "OPENING".equals(l.getType()) || "CLOSING".equals(l.getType());
            b.append(edge ? "<tr class='edge'>" : "<tr>")
             .append("<td>").append(l.getDate().format(D)).append("</td><td>").append(esc(l.getReference()))
             .append("</td><td>").append(esc(l.getDescription())).append("</td><td class='r'>")
             .append(amt(l.getDebit())).append("</td><td class='r'>").append(amt(l.getCredit()))
             .append("</td><td class='r'>").append(money(l.getBalance())).append("</td></tr>");
            dr = dr.add(l.getDebit()); cr = cr.add(l.getCredit());
        }
        b.append("<tr class='edge'><td colspan='3'>Totals for the period</td><td class='r'>").append(money(dr))
         .append("</td><td class='r'>").append(money(cr)).append("</td><td></td></tr></table>");
        if (h.getOnAccount().signum() > 0)
            b.append("<p>Received on account, not yet allocated to an invoice: Rs ").append(money(h.getOnAccount()))
             .append(" (already deducted in the balance above).</p>");
        b.append("<p class='small'>Cheques are credited when they clear. Tax withheld is shown with the certificate number "
                + "where one was given. Please send your payment advice with each cheque so it can be matched to the invoices.</p>");
        open(tail(b), "statement_");
    }

    public void ageing(List<HospitalAgeingRow> rows) {
        StringBuilder b = head("Hospital Dues — Ageing as of " + LocalDate.now().format(D));
        b.append("<table><tr><th>Hospital</th><th>Type</th><th class='r'>Credit days</th>");
        for (String s : HospitalLedgerMath.BUCKETS) b.append("<th class='r'>").append(s).append(" days</th>");
        b.append("<th class='r'>Total</th><th class='r'>Overdue</th><th class='r'>Disputed</th><th class='r'>On account</th>")
         .append("<th class='r'>Cheques pending</th></tr>");
        BigDecimal[] tot = new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO};
        BigDecimal t = BigDecimal.ZERO, od = BigDecimal.ZERO;
        for (HospitalAgeingRow r : rows) {
            b.append("<tr><td>").append(esc(r.getCustomerName()))
             .append(r.getLastBounceDate() != null ? " <span class='warn'>! bounced " + r.getLastBounceDate().format(D) + "</span>" : "")
             .append("</td><td>").append(esc(nz(r.getHospitalType()))).append("</td><td class='r'>").append(r.getCreditDays()).append("</td>");
            for (int i = 0; i < 5; i++) { b.append("<td class='r'>").append(amt(r.getBucket(i))).append("</td>"); tot[i] = tot[i].add(r.getBucket(i)); }
            b.append("<td class='r'><b>").append(money(r.getTotal())).append("</b></td><td class='r'>").append(amt(r.getOverdue()))
             .append("</td><td class='r'>").append(amt(r.getDisputed())).append("</td><td class='r'>").append(amt(r.getOnAccount()))
             .append("</td><td class='r'>").append(amt(r.getPendingCheques())).append("</td></tr>");
            t = t.add(r.getTotal()); od = od.add(r.getOverdue());
        }
        b.append("<tr class='edge'><td colspan='3'>Total</td>");
        for (BigDecimal x : tot) b.append("<td class='r'>").append(money(x)).append("</td>");
        b.append("<td class='r'>").append(money(t)).append("</td><td class='r'>").append(money(od)).append("</td><td colspan='3'></td></tr></table>");
        b.append("<p class='small'>Age is counted from the invoice date. Overdue = past the invoice's due date "
                + "(invoice date + the hospital's credit days). Only cleared cheques reduce what is owed.</p>");
        open(tail(b), "ageing_");
    }

    /** Tax withheld (for the tax-credit claim), penalties and write-offs (losses). */
    public void deductions(LocalDate from, LocalDate to, List<HospitalAllocation> rows) {
        StringBuilder b = head("Tax Withheld, Penalties and Write-offs — " + from.format(D) + " to " + to.format(D));
        b.append("<table><tr><th>Date</th><th>Hospital</th><th>Invoice</th><th>Receipt / cheque</th>")
         .append("<th class='r'>Income tax</th><th>Certificate</th><th class='r'>Sales tax</th><th class='r'>Penalty</th>")
         .append("<th class='r'>Written off</th><th>Note</th></tr>");
        BigDecimal it = BigDecimal.ZERO, st = BigDecimal.ZERO, pe = BigDecimal.ZERO, wo = BigDecimal.ZERO;
        for (HospitalAllocation a : rows) {
            b.append("<tr><td>").append(a.getReceiptDate() != null ? a.getReceiptDate().format(D) : "").append("</td><td>")
             .append(esc(a.getCustomerName())).append("</td><td>").append(esc(a.getInvoiceNumber())).append("</td><td>")
             .append(esc(nz(a.getReceiptNo()))).append(a.getChequeNo() != null ? " / " + esc(a.getChequeNo()) : "")
             .append("</td><td class='r'>").append(amt(a.getWhtIncome())).append("</td><td>").append(esc(nz(a.getTaxCertificate())))
             .append("</td><td class='r'>").append(amt(a.getWhtSales())).append("</td><td class='r'>").append(amt(a.getPenalty()))
             .append("</td><td class='r'>").append(amt(a.getWrittenOff())).append("</td><td>").append(esc(nz(a.getNote()))).append("</td></tr>");
            it = it.add(a.getWhtIncome()); st = st.add(a.getWhtSales()); pe = pe.add(a.getPenalty()); wo = wo.add(a.getWrittenOff());
        }
        b.append("<tr class='edge'><td colspan='4'>Total</td><td class='r'>").append(money(it)).append("</td><td></td><td class='r'>")
         .append(money(st)).append("</td><td class='r'>").append(money(pe)).append("</td><td class='r'>").append(money(wo))
         .append("</td><td></td></tr></table>");
        b.append("<p class='small'>Income and sales tax withheld are tax credits: keep each certificate. "
                + "Penalties and write-offs are losses. Only amounts on cleared cheques (and write-offs) are listed.</p>");
        open(tail(b), "hospital_deductions_");
    }

    /** A list of invoices to chase (approved-but-unpaid before 30 June, disputed, …). */
    public void invoiceList(String title, List<HospitalInvoice> list) {
        StringBuilder b = head(title);
        b.append("<table><tr><th>Invoice</th><th>Date</th><th>Hospital</th><th>PO / Ref</th><th>Stage</th><th>Status</th>")
         .append("<th class='r'>Total</th><th class='r'>Outstanding</th><th class='r'>Disputed</th></tr>");
        BigDecimal t = BigDecimal.ZERO;
        for (HospitalInvoice i : list) {
            b.append("<tr><td>").append(esc(i.getInvoiceNumber())).append("</td><td>")
             .append(i.getInvoiceDate() != null ? i.getInvoiceDate().format(D) : "").append("</td><td>")
             .append(esc(i.getCustomerName())).append("</td><td>").append(esc(nz(i.getRefNumber()))).append("</td><td>")
             .append(esc(nz(i.getStage()))).append("</td><td>").append(esc(nz(i.getStatus()))).append("</td><td class='r'>")
             .append(money(i.getTotalAmount())).append("</td><td class='r'>").append(money(i.getBalance()))
             .append("</td><td class='r'>").append(amt(i.getDisputedAmount())).append("</td></tr>");
            t = t.add(i.getBalance());
        }
        b.append("<tr class='edge'><td colspan='7'>Total outstanding</td><td class='r'>").append(money(t)).append("</td><td></td></tr></table>");
        open(tail(b), "hospital_list_");
    }

    // ── HTML helpers ──────────────────────────────────────────────────────────

    private StringBuilder head(String title) {
        StringBuilder b = new StringBuilder("<!DOCTYPE html><html><head><meta charset='utf-8'><title>")
            .append(esc(title)).append("</title><style>")
            .append("body{font-family:Segoe UI,Arial,sans-serif;font-size:12px;color:#222;margin:24px}")
            .append("h1{font-size:18px;margin:0}h2{font-size:15px;margin:6px 0 14px;color:#333}")
            .append(".store{border-bottom:2px solid #1A237E;padding-bottom:8px;margin-bottom:10px}")
            .append(".meta{display:flex;justify-content:space-between;margin-bottom:12px}")
            .append("table{border-collapse:collapse;width:100%}th,td{border:1px solid #bbb;padding:4px 6px;vertical-align:top}")
            .append("th{background:#E8EAF6;text-align:left}.r{text-align:right;white-space:nowrap}")
            .append("tr.edge td{font-weight:bold;background:#F5F5F5}.small{color:#666;font-size:11px}.warn{color:#C62828}")
            .append("@media print{body{margin:10mm}}</style></head><body>");
        b.append("<div class='store'><h1>").append(esc(AppConfig.get("store_name", "Darshan Medical Store"))).append("</h1>")
         .append(esc(AppConfig.get("store_address", ""))).append(" ")
         .append(esc(AppConfig.get("store_phone", ""))).append("</div><h2>").append(esc(title)).append("</h2>");
        return b;
    }

    private String tail(StringBuilder b) {
        return b.append("<p class='small'>Printed ").append(LocalDate.now().format(D)).append("</p></body></html>").toString();
    }

    private void open(String html, String prefix) {
        try {
            File f = Files.createTempFile(prefix, ".html").toFile();
            Files.writeString(f.toPath(), html, StandardCharsets.UTF_8);
            Desktop.getDesktop().browse(f.toURI());
        } catch (Exception e) {
            throw new RuntimeException("Could not open the report: " + e.getMessage(), e);
        }
    }

    private static String money(BigDecimal v) { return String.format("%,.2f", v == null ? BigDecimal.ZERO : v); }
    private static String amt(BigDecimal v) { return v == null || v.signum() == 0 ? "" : money(v); }
    private static String nz(String s) { return s == null ? "" : s; }
    private static String esc(String s) {
        return nz(s).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
}
