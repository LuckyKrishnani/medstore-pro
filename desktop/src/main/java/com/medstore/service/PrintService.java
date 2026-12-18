package com.medstore.service;

import com.medstore.config.AppConfig;
import com.medstore.model.Bill;
import com.medstore.model.BillItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.print.Doc;
import javax.print.DocFlavor;
import javax.print.DocPrintJob;
import javax.print.PrintException;
import javax.print.PrintServiceLookup;
import javax.print.SimpleDoc;
import javax.print.attribute.HashPrintRequestAttributeSet;
import javax.print.attribute.PrintRequestAttributeSet;
import javax.print.attribute.standard.Copies;
import java.io.*;
import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;

/**
 * Thermal receipt printer via Java Print Service API (ESC/POS raw bytes).
 *
 * NOTE: This class is named PrintService; the Java API interface is
 *       javax.print.PrintService — always referenced fully-qualified below.
 */
public class PrintService {

    private static final Logger log = LoggerFactory.getLogger(PrintService.class);
    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("dd-MM-yyyy HH:mm");

    // ─── ESC/POS commands ─────────────────────────────────────────────────────
    private static final byte[] INIT      = {0x1B, 0x40};
    private static final byte[] BOLD_ON   = {0x1B, 0x45, 0x01};
    private static final byte[] BOLD_OFF  = {0x1B, 0x45, 0x00};
    private static final byte[] ALIGN_CTR = {0x1B, 0x61, 0x01};
    private static final byte[] ALIGN_LFT = {0x1B, 0x61, 0x00};
    private static final byte[] ALIGN_RGT = {0x1B, 0x61, 0x02};
    private static final byte[] CUT       = {0x1D, 0x56, 0x00};
    private static final byte[] LF        = {0x0A};
    private static final byte[] DH_ON     = {0x1D, 0x21, 0x11};
    private static final byte[] DH_OFF    = {0x1D, 0x21, 0x00};

    // ─── Public API ───────────────────────────────────────────────────────────

    public void printReceipt(Bill bill, String printerName) throws PrintException {
        byte[] data = buildReceiptBytes(bill);
        sendToThermalPrinter(data, printerName);
    }

    /** Returns printer names for the Settings combo-box. */
    public List<String> getAvailablePrinters() {
        return Arrays.stream(
                PrintServiceLookup.lookupPrintServices(null, null))
            .map(javax.print.PrintService::getName)
            .toList();
    }

    // ─── Receipt builder ──────────────────────────────────────────────────────

    private byte[] buildReceiptBytes(Bill bill) {
        int    width   = AppConfig.getInt("printer.receipt.width", 48);
        String store   = AppConfig.get("store_name",    "Darshan Medical Store");
        String address = AppConfig.get("store_address", "");
        String phone   = AppConfig.get("store_phone",   "");
        String cur     = AppConfig.get("currency_symbol", "Rs.");
        String footer  = AppConfig.get("receipt_footer",  "Thank you!");

        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(buf)) {

            write(dos, INIT);

            // Header
            write(dos, ALIGN_CTR);
            write(dos, DH_ON);  write(dos, BOLD_ON);
            writeLn(dos, store);
            write(dos, DH_OFF); write(dos, BOLD_OFF);
            if (!address.isBlank()) writeLn(dos, address);
            if (!phone.isBlank())   writeLn(dos, "Ph: " + phone);
            writeLn(dos, divider(width, '-'));
            write(dos, ALIGN_LFT);

            // Meta
            write(dos, BOLD_ON);
            writeLn(dos, "Invoice : " + bill.getInvoiceNumber());
            write(dos, BOLD_OFF);
            writeLn(dos, "Date    : " + (bill.getBillDate() != null ? bill.getBillDate().format(DT_FMT) : ""));
            writeLn(dos, "Customer: " + bill.getCustomerName());
            writeLn(dos, "Cashier : " + bill.getSalesmanUserId());
            writeLn(dos, divider(width, '-'));

            // Column headers
            write(dos, BOLD_ON);
            writeLn(dos, padRight("ITEM", width - 20) + padLeft("QTY", 5) + padLeft("RATE", 7) + padLeft("AMT", 8));
            write(dos, BOLD_OFF);
            writeLn(dos, divider(width, '-'));

            // Items
            for (BillItem item : bill.getItems()) {
                String line = padRight(truncate(item.getMedicineName(), width - 20), width - 20)
                    + padLeft(item.getQuantity().stripTrailingZeros().toPlainString() + (item.isStrip() ? "s" : "p"), 5)
                    + padLeft(item.getUnitPrice().toPlainString(), 7)
                    + padLeft(item.getLineTotal().toPlainString(), 8);
                writeLn(dos, line);
                if ((item.getBatchNumber() != null && !item.getBatchNumber().isBlank()) || item.getExpiryDate() != null) {
                    writeLn(dos, "  Batch " + (item.getBatchNumber() == null ? "-" : item.getBatchNumber())
                        + (item.getExpiryDate() != null ? "  Exp " + com.medstore.model.BatchRules.formatMonthYear(item.getExpiryDate()) : ""));
                }
                if (item.getDiscountPercent() != null
                        && item.getDiscountPercent().compareTo(BigDecimal.ZERO) > 0) {
                    writeLn(dos, "  Disc " + item.getDiscountPercent() + "%");
                }
            }

            // Totals
            writeLn(dos, divider(width, '='));
            write(dos, BOLD_ON); write(dos, ALIGN_RGT);
            writeLn(dos, "Subtotal : " + cur + " " + bill.getSubtotal().toPlainString());
            writeLn(dos, "Discount : " + cur + " " + bill.getDiscountAmount().toPlainString());
            writeLn(dos, "Tax      : " + cur + " " + bill.getTaxAmount().toPlainString());
            writeLn(dos, divider(width, '-'));
            write(dos, DH_ON);
            writeLn(dos, "TOTAL: " + cur + " " + bill.getTotalAmount().toPlainString());
            write(dos, DH_OFF); write(dos, BOLD_OFF); write(dos, ALIGN_LFT);
            writeLn(dos, "Paid     : " + cur + " " + bill.getAmountPaid().toPlainString());
            writeLn(dos, "Change   : " + cur + " " + bill.getChangeAmount().toPlainString());
            writeLn(dos, "Payment  : " + bill.getPaymentMethod());
            writeLn(dos, divider(width, '-'));

            // Footer
            write(dos, ALIGN_CTR);
            writeLn(dos, footer);
            // Return policy on every receipt
            StringBuilder ln = new StringBuilder();
            for (String w : com.medstore.util.ReturnPolicy.text().split(" ")) {
                if (ln.length() > 0 && ln.length() + 1 + w.length() > width) { writeLn(dos, ln.toString()); ln.setLength(0); }
                if (ln.length() > 0) ln.append(' ');
                ln.append(w);
            }
            if (ln.length() > 0) writeLn(dos, ln.toString());
            writeLn(dos, ""); writeLn(dos, ""); writeLn(dos, "");
            write(dos, CUT);

        } catch (IOException e) {
            log.error("Error building receipt bytes", e);
        }
        return buf.toByteArray();
    }

    // ─── Printer dispatch ─────────────────────────────────────────────────────

    private void sendToThermalPrinter(byte[] data, String printerName) throws PrintException {
        DocFlavor flavor = DocFlavor.BYTE_ARRAY.AUTOSENSE;

        // Use fully-qualified javax.print.PrintService to avoid name clash
        javax.print.PrintService[] services =
            PrintServiceLookup.lookupPrintServices(flavor, null);

        javax.print.PrintService target = null;
        if (printerName != null && !printerName.isBlank()) {
            for (javax.print.PrintService ps : services) {
                if (ps.getName().equalsIgnoreCase(printerName)) {
                    target = ps;
                    break;
                }
            }
        }
        if (target == null) target = PrintServiceLookup.lookupDefaultPrintService();
        if (target == null) throw new PrintException("No print service found.");

        DocPrintJob job = target.createPrintJob();
        Doc doc = new SimpleDoc(data, flavor, null);
        PrintRequestAttributeSet attrs = new HashPrintRequestAttributeSet();
        attrs.add(new Copies(1));
        job.print(doc, attrs);
        log.info("Receipt printed on: {}", target.getName());
    }

    // ─── Helpers ──────────────────────────────────────────────────────────────

    private void write(DataOutputStream dos, byte[] b)  throws IOException { dos.write(b); }

    private void writeLn(DataOutputStream dos, String s) throws IOException {
        dos.write(s.getBytes("UTF-8"));
        dos.write(LF);
    }

    private String divider(int w, char ch) { return String.valueOf(ch).repeat(w); }
    private String padRight(String s, int w) { return String.format("%-" + w + "s", s); }
    private String padLeft(String s,  int w) { return String.format("%" + w + "s", s); }
    private String truncate(String s, int w) { return s.length() > w ? s.substring(0, w - 1) + "." : s; }
}
