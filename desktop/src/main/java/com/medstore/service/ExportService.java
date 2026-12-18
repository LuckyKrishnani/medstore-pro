package com.medstore.service;

import com.itextpdf.text.*;
import com.itextpdf.text.pdf.*;
import com.medstore.config.AppConfig;

import com.medstore.model.Bill;
import com.medstore.model.BillItem;
import com.medstore.model.CashFlowEntry;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Excel export via Apache POI and PDF invoice export via iText 5.
 */
public class ExportService {

    private static final Logger log = LoggerFactory.getLogger(ExportService.class);
    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm");
    private static final DateTimeFormatter D_FMT  = DateTimeFormatter.ofPattern("dd-MMM-yyyy");

    // ─── Excel: Sales Report ──────────────────────────────────────────────────

    public void exportSalesReportExcel(LocalDateTime from, LocalDateTime to, Path outputPath) throws Exception {
        java.util.List<Map<String, Object>> rows = fetchSalesRows(from, to);

        try (XSSFWorkbook wb = new XSSFWorkbook();
             FileOutputStream fos = new FileOutputStream(outputPath.toFile())) {

            Sheet sheet = wb.createSheet("Sales Report");

            CellStyle headerStyle = wb.createCellStyle();
            headerStyle.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            Font headerFont = wb.createFont();
            headerFont.setBold(true);
            headerFont.setColor(IndexedColors.WHITE.getIndex());
            headerStyle.setFont(headerFont);

            // Title row
            Row titleRow = sheet.createRow(0);
            Cell titleCell = titleRow.createCell(0);
            titleCell.setCellValue(AppConfig.get("store_name", "MedStore Pro") +
                " — Sales Report (" + from.format(D_FMT) + " to " + to.format(D_FMT) + ")");
            CellStyle titleStyle = wb.createCellStyle();
            Font titleFont = wb.createFont();
            titleFont.setBold(true);
            titleFont.setFontHeightInPoints((short) 14);
            titleStyle.setFont(titleFont);
            titleCell.setCellStyle(titleStyle);

            // Column headers
            String[] headers = {"Invoice No", "Date", "Customer", "Salesman",
                                 "Subtotal", "Discount", "Tax", "Total", "Payment", "Status"};
            Row hRow = sheet.createRow(2);
            for (int i = 0; i < headers.length; i++) {
                Cell c = hRow.createCell(i);
                c.setCellValue(headers[i]);
                c.setCellStyle(headerStyle);
            }

            CellStyle numStyle = wb.createCellStyle();
            numStyle.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));

            int rowNum = 3;
            BigDecimal grandTotal = BigDecimal.ZERO;
            for (Map<String, Object> row : rows) {
                Row dr = sheet.createRow(rowNum++);
                dr.createCell(0).setCellValue(str(row.get("invoice_number")));
                dr.createCell(1).setCellValue(str(row.get("bill_date")));
                dr.createCell(2).setCellValue(str(row.get("customer_name")));
                dr.createCell(3).setCellValue(str(row.get("salesman_user_id")));
                setNum(dr, 4, row.get("subtotal"),        numStyle);
                setNum(dr, 5, row.get("discount_amount"), numStyle);
                setNum(dr, 6, row.get("tax_amount"),      numStyle);
                setNum(dr, 7, row.get("total_amount"),    numStyle);
                dr.createCell(8).setCellValue(str(row.get("payment_method")));
                dr.createCell(9).setCellValue(str(row.get("status")));

                Object tot = row.get("total_amount");
                if (tot instanceof BigDecimal bd) grandTotal = grandTotal.add(bd);
            }

            Row totalRow = sheet.createRow(rowNum + 1);
            CellStyle boldStyle = wb.createCellStyle();
            Font boldFont = wb.createFont();
            boldFont.setBold(true);
            boldStyle.setFont(boldFont);
            Cell lbl = totalRow.createCell(6);
            lbl.setCellValue("GRAND TOTAL");
            lbl.setCellStyle(boldStyle);
            Cell totCell = totalRow.createCell(7);
            totCell.setCellValue(grandTotal.doubleValue());
            totCell.setCellStyle(numStyle);

            for (int i = 0; i < headers.length; i++) sheet.autoSizeColumn(i);
            wb.write(fos);
        }
        log.info("Excel sales report exported to {}", outputPath);
    }

    // ─── Excel: Cash Flow Ledger ──────────────────────────────────────────────

    public void exportCashFlowExcel(java.util.List<CashFlowEntry> entries, Path outputPath) throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook();
             FileOutputStream fos = new FileOutputStream(outputPath.toFile())) {

            Sheet sheet = wb.createSheet("Cash Flow");
            CellStyle headerStyle = createHeaderStyle(wb);
            CellStyle numStyle = wb.createCellStyle();
            numStyle.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));

            // Title
            Row titleRow = sheet.createRow(0);
            Cell titleCell = titleRow.createCell(0);
            titleCell.setCellValue(AppConfig.get("store_name", "MedStore Pro") + " — Cash Flow Ledger");
            CellStyle titleStyle = wb.createCellStyle();
            Font titleFont = wb.createFont(); titleFont.setBold(true); titleFont.setFontHeightInPoints((short) 13);
            titleStyle.setFont(titleFont); titleCell.setCellStyle(titleStyle);

            // Headers
            String[] headers = {"Date / Time", "Type", "Reference", "Description", "Credit (Rs.)", "Debit (Rs.)", "Balance"};
            Row hRow = sheet.createRow(2);
            for (int i = 0; i < headers.length; i++) {
                Cell c = hRow.createCell(i); c.setCellValue(headers[i]); c.setCellStyle(headerStyle);
            }

            int rowNum = 3;
            for (CashFlowEntry e : entries) {
                Row dr = sheet.createRow(rowNum++);
                dr.createCell(0).setCellValue(e.getEntryDate() != null ? e.getEntryDate().format(DT_FMT) : "");
                dr.createCell(1).setCellValue(e.getEntryType());
                dr.createCell(2).setCellValue(e.getReferenceNumber() != null ? e.getReferenceNumber() : "");
                dr.createCell(3).setCellValue(e.getDescription() != null ? e.getDescription() : "");
                setNum(dr, 4, e.getCreditAmount(), numStyle);
                setNum(dr, 5, e.getDebitAmount(),  numStyle);
                setNum(dr, 6, e.getRunningBalance(), numStyle);
            }
            for (int i = 0; i < headers.length; i++) sheet.autoSizeColumn(i);
            wb.write(fos);
        }
        log.info("Cash flow Excel exported to {}", outputPath);
    }

    // ─── Excel: Inventory Report ──────────────────────────────────────────────

    public void exportInventoryExcel(Path outputPath) throws Exception {
        // Rows come from the cloud server (own branch, or the branch head office is viewing)
        java.util.List<Map<String, Object>> rows = new com.medstore.dao.ExportDAO().getInventoryRows();

        try (XSSFWorkbook wb = new XSSFWorkbook();
             FileOutputStream fos = new FileOutputStream(outputPath.toFile())) {

            Sheet sheet = wb.createSheet("Inventory");
            CellStyle headerStyle = createHeaderStyle(wb);
            String[] headers = {"Branch", "Barcode", "Name", "Generic", "Manufacturer", "Category",
                                 "Unit", "Stock", "Min.Stock", "Purchase", "Sale Price",
                                 "Expiry", "Batch", "Rack"};
            String[] keys    = {"branch_code", "barcode", "name", "generic_name", "manufacturer", "category",
                                 "unit", "stock_quantity", "minimum_stock", "purchase_price", "sale_price",
                                 "expiry_date", "batch_number", "rack_location"};
            Row hRow = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                Cell c = hRow.createCell(i);
                c.setCellValue(headers[i]);
                c.setCellStyle(headerStyle);
            }
            int row = 1;
            for (Map<String, Object> r : rows) {
                Row dr = sheet.createRow(row++);
                for (int i = 0; i < keys.length; i++) {
                    Object v = r.get(keys[i]);
                    Cell cell = dr.createCell(i);
                    if (v instanceof Number n) cell.setCellValue(n.doubleValue());
                    else cell.setCellValue(v == null ? "" : v.toString());
                }
            }
            for (int i = 0; i < headers.length; i++) sheet.autoSizeColumn(i);
            wb.write(fos);
        }
        log.info("Inventory Excel exported to {}", outputPath);
    }

    // ─── PDF: Invoice ─────────────────────────────────────────────────────────

    public void exportInvoicePdf(Bill bill, Path outputPath) throws Exception {
        Document doc = new Document(PageSize.A5);
        PdfWriter.getInstance(doc, new FileOutputStream(outputPath.toFile()));
        doc.open();

        String storeName    = AppConfig.get("store_name",    "MedStore Pro");
        String storeAddress = AppConfig.get("store_address", "");
        String storePhone   = AppConfig.get("store_phone",   "");
        String gstin        = AppConfig.get("gstin",         "");
        String currency     = AppConfig.get("currency_symbol", "Rs.");

        com.itextpdf.text.Font titleFont  = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16);
        com.itextpdf.text.Font subFont    = FontFactory.getFont(FontFactory.HELVETICA, 9);
        com.itextpdf.text.Font boldFont   = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 9);
        com.itextpdf.text.Font normalFont = FontFactory.getFont(FontFactory.HELVETICA, 8);

        Paragraph p = new Paragraph(storeName, titleFont);
        p.setAlignment(Element.ALIGN_CENTER);
        doc.add(p);

        if (!storeAddress.isBlank()) {
            Paragraph addr = new Paragraph(storeAddress, subFont);
            addr.setAlignment(Element.ALIGN_CENTER);
            doc.add(addr);
        }
        if (!storePhone.isBlank()) {
            Paragraph ph = new Paragraph("Ph: " + storePhone, subFont);
            ph.setAlignment(Element.ALIGN_CENTER);
            doc.add(ph);
        }
        if (!gstin.isBlank()) {
            Paragraph g = new Paragraph("GSTIN: " + gstin, subFont);
            g.setAlignment(Element.ALIGN_CENTER);
            doc.add(g);
        }

        doc.add(new Paragraph("─────────────────────────────────────", subFont));

        PdfPTable meta = new PdfPTable(2);
        meta.setWidthPercentage(100);
        addMetaCell(meta, "Invoice No:", bill.getInvoiceNumber(), boldFont, normalFont);
        addMetaCell(meta, "Date:",
            bill.getBillDate() != null ? bill.getBillDate().format(DT_FMT) : "", boldFont, normalFont);
        addMetaCell(meta, "Customer:", bill.getCustomerName(), boldFont, normalFont);
        addMetaCell(meta, "Salesman:", bill.getSalesmanUserId(), boldFont, normalFont);
        meta.setSpacingAfter(6);
        doc.add(meta);

        // Items table
        PdfPTable items = new PdfPTable(new float[]{4, 1, 2, 1, 2});
        items.setWidthPercentage(100);
        String[] colHeaders = {"Medicine", "Qty", "Rate", "Disc%", "Total"};
        for (String h : colHeaders) {
            PdfPCell hCell = new PdfPCell(new Phrase(h, boldFont));
            hCell.setBackgroundColor(new BaseColor(21, 101, 192));
            hCell.setPadding(4);
            hCell.setHorizontalAlignment(Element.ALIGN_CENTER);
            items.addCell(hCell);
        }
        for (BillItem item : bill.getItems()) {
            items.addCell(new Phrase(item.getMedicineName(), normalFont));
            items.addCell(new Phrase(item.getQuantity().toPlainString(), normalFont));
            items.addCell(new Phrase(item.getUnitPrice().toPlainString(), normalFont));
            items.addCell(new Phrase(
                item.getDiscountPercent() != null
                    ? item.getDiscountPercent().toPlainString() + "%" : "0%", normalFont));
            items.addCell(new Phrase(item.getLineTotal().toPlainString(), normalFont));
        }
        items.setSpacingAfter(6);
        doc.add(items);

        doc.add(new Paragraph("─────────────────────────────────────", subFont));

        PdfPTable totals = new PdfPTable(2);
        totals.setWidthPercentage(60);
        totals.setHorizontalAlignment(Element.ALIGN_RIGHT);
        addTotalRow(totals, "Subtotal:",  currency + " " + bill.getSubtotal().toPlainString(),      normalFont, boldFont);
        addTotalRow(totals, "Discount:",  "- " + currency + " " + bill.getDiscountAmount().toPlainString(), normalFont, normalFont);
        addTotalRow(totals, "Tax:",       currency + " " + bill.getTaxAmount().toPlainString(),      normalFont, normalFont);
        addTotalRow(totals, "TOTAL:",     currency + " " + bill.getTotalAmount().toPlainString(),    boldFont,   boldFont);
        addTotalRow(totals, "Paid:",      currency + " " + bill.getAmountPaid().toPlainString(),     normalFont, normalFont);
        addTotalRow(totals, "Change:",    currency + " " + bill.getChangeAmount().toPlainString(),   normalFont, normalFont);
        doc.add(totals);

        doc.add(new Paragraph("─────────────────────────────────────", subFont));
        String footer = AppConfig.get("receipt_footer", "Thank you for your purchase!");
        Paragraph fp = new Paragraph(footer + "\n" + com.medstore.util.ReturnPolicy.text(), subFont);
        fp.setAlignment(Element.ALIGN_CENTER);
        doc.add(fp);

        doc.close();
        log.info("Invoice PDF generated: {}", outputPath);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private java.util.List<Map<String, Object>> fetchSalesRows(LocalDateTime from, LocalDateTime to) throws SQLException {
        // Rows come from the cloud server, limited to the branch being viewed
        return new com.medstore.dao.ExportDAO().getSalesRows(from, to);
    }

    private CellStyle createHeaderStyle(XSSFWorkbook wb) {
        CellStyle s = wb.createCellStyle();
        s.setFillForegroundColor(IndexedColors.DARK_BLUE.getIndex());
        s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        Font f = wb.createFont();
        f.setBold(true);
        f.setColor(IndexedColors.WHITE.getIndex());
        s.setFont(f);
        return s;
    }

    private void setNum(Row row, int col, Object val, CellStyle style) {
        Cell c = row.createCell(col);
        if (val instanceof BigDecimal bd) c.setCellValue(bd.doubleValue());
        else if (val instanceof Number n) c.setCellValue(n.doubleValue());
        else c.setCellValue(0.0);
        c.setCellStyle(style);
    }

    private void addMetaCell(PdfPTable t, String label, String value,
                              com.itextpdf.text.Font boldF,
                              com.itextpdf.text.Font normF) {
        t.addCell(new Phrase(label, boldF));
        t.addCell(new Phrase(value != null ? value : "", normF));
    }

    private void addTotalRow(PdfPTable t, String label, String value,
                              com.itextpdf.text.Font lf,
                              com.itextpdf.text.Font vf) {
        PdfPCell lCell = new PdfPCell(new Phrase(label, lf));
        lCell.setBorder(Rectangle.NO_BORDER);
        PdfPCell vCell = new PdfPCell(new Phrase(value, vf));
        vCell.setBorder(Rectangle.NO_BORDER);
        vCell.setHorizontalAlignment(Element.ALIGN_RIGHT);
        t.addCell(lCell);
        t.addCell(vCell);
    }

    private String str(Object o) { return o != null ? String.valueOf(o) : ""; }
}
