package com.medstore.controller;

import com.medstore.util.Styles;
import com.medstore.config.AppConfig;
import com.medstore.model.Bill;
import com.medstore.model.BillItem;
import com.medstore.service.PrintService;
import com.medstore.util.BarcodeUtil;
import javafx.fxml.FXML;
import javafx.print.PageLayout;
import javafx.print.PageOrientation;
import javafx.print.Paper;
import javafx.print.Printer;
import javafx.print.PrinterJob;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Thermal receipt print preview.
 * Layout matches 80 mm paper (330 px wide).
 * Items are rendered as text rows (no TableView) for true receipt look.
 */
public class PrintPreviewController {

    private static final Logger log = LoggerFactory.getLogger(PrintPreviewController.class);
    private static final DateTimeFormatter DT_FMT = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm");

    // Receipt labels use the "receipt-mono" class (Courier New 12px, black on the white paper)

    // ── FXML bindings ────────────────────────────────────────────────────────────
    @FXML private VBox      previewPane;
    @FXML private Label     storeNameLabel;
    @FXML private Label     storeAddressLabel;
    @FXML private Label     storePhoneLabel;
    @FXML private Label     invoiceLabel;
    @FXML private Label     dateLabel;
    @FXML private Label     custLabel;
    @FXML private Label     cashierLabel;
    @FXML private Label     paymentLabel;
    @FXML private VBox      itemsVBox;          // item rows built here
    @FXML private Label     subtotalLabel;
    @FXML private Label     discLabel;
    @FXML private Label     taxLabel;
    @FXML private Label     totalLabel;
    @FXML private Label     paidLabel;
    @FXML private Label     changeLabel;
    @FXML private Label     footerLabel;
    @FXML private Button    printButton;
    @FXML private ImageView barcodeImage;
    @FXML private Label     barcodeLabel;

    private Bill         bill;
    private PrintService printService;
    private boolean      printed = false;

    // ── Populate ─────────────────────────────────────────────────────────────────

    public void loadBill(Bill bill, PrintService printService) {
        this.bill         = bill;
        this.printService = printService;

        String cur    = AppConfig.get("currency_symbol", "Rs.");
        String store  = AppConfig.get("store_name",     "Darshan Medical Store");
        String addr   = AppConfig.get("store_address",  "");
        String phone  = AppConfig.get("store_phone",    "");
        String footer = AppConfig.get("receipt_footer", "Thank you for your purchase!");

        // Store header
        storeNameLabel.setText(store);
        storeAddressLabel.setText(addr);
        storeAddressLabel.setManaged(!addr.isBlank());
        storeAddressLabel.setVisible(!addr.isBlank());
        storePhoneLabel.setText(phone.isBlank() ? "" : "Ph: " + phone);
        storePhoneLabel.setManaged(!phone.isBlank());
        storePhoneLabel.setVisible(!phone.isBlank());

        // Meta
        invoiceLabel.setText(bill.getInvoiceNumber() != null ? "#" + bill.getInvoiceNumber() : "");
        dateLabel.setText(bill.getBillDate() != null ? bill.getBillDate().format(DT_FMT) : "");
        custLabel.setText(bill.getCustomerName() != null ? bill.getCustomerName() : "Walk-in");
        cashierLabel.setText(bill.getSalesmanUserId() != null ? bill.getSalesmanUserId() : "");
        paymentLabel.setText(bill.getPaymentMethod() != null ? bill.getPaymentMethod() : "");

        // Item rows
        itemsVBox.getChildren().clear();
        List<BillItem> items = bill.getItems() != null ? bill.getItems() : List.of();
        for (BillItem item : items) {
            itemsVBox.getChildren().add(buildItemRow(item));
        }

        // Totals
        subtotalLabel.setText(cur + " " + fmt(bill.getSubtotal()));
        discLabel.setText(    cur + " " + fmt(bill.getDiscountAmount()));
        taxLabel.setText(     cur + " " + fmt(bill.getTaxAmount()));
        totalLabel.setText(   cur + " " + fmt(bill.getTotalAmount()));
        paidLabel.setText(    cur + " " + fmt(bill.getAmountPaid()));
        changeLabel.setText(  cur + " " + fmt(bill.getChangeAmount()));

        footerLabel.setText(footer + "\n" + com.medstore.util.ReturnPolicy.text());

        // Barcode (encodes invoice number — scanning opens this bill)
        String invNo = bill.getInvoiceNumber();
        if (invNo != null && !invNo.isBlank()) {
            Image barcode = BarcodeUtil.generate(invNo, 280, 64);
            if (barcode != null) barcodeImage.setImage(barcode);
            // Show spaced-out digits under barcode
            barcodeLabel.setText(spacedChars(invNo));
        }
    }

    // ── Item row builder ─────────────────────────────────────────────────────────

    // Detail-row column widths (used in line 2 of each item)
    private static final double W_QTY   =  40;
    private static final double W_TYPE  =  36;
    private static final double W_PRICE =  72;
    private static final double W_DISC  =  44;
    private static final double W_TOTAL =  80;
    private static final double W_FULL  = 306; // full receipt width

    /**
     * Two-line item layout:
     *   Line 1: Full medicine name (full width, no truncation)
     *   Line 2: Qty | L/P | Unit Price | Disc% | Total
     */
    private VBox buildItemRow(BillItem item) {
        VBox block = new VBox(1);

        // Line 1 — full medicine name
        String rawName = item.getMedicineName() != null ? item.getMedicineName() : "";
        boolean loose  = item.isStrip();
        String  name   = rawName.replace("[Loose]", "").trim();
        Label lName = new Label(name);
        Styles.set(lName, "receipt-mono", "fw-bold");
        lName.setWrapText(false);
        lName.setPrefWidth(W_FULL);
        lName.setMaxWidth(W_FULL);

        // Line 2 — detail columns
        HBox detail = new HBox(0);

        String qty = item.getQuantity() != null ? item.getQuantity().toPlainString() : "1";
        Label lQty = col(qty, W_QTY);

        Label lType = new Label(loose ? "Stp" : "Pck");
        Styles.set(lType, "receipt-mono", "align-center", loose ? "receipt-strip" : "receipt-pack");
        lType.setPrefWidth(W_TYPE);
        lType.setMinWidth(W_TYPE);
        lType.setMaxWidth(W_TYPE);
        lType.setAlignment(javafx.geometry.Pos.CENTER);

        String price = item.getUnitPrice() != null ? item.getUnitPrice().toPlainString() : "0.00";
        Label lPrice = col(price, W_PRICE);

        String disc = (item.getDiscountPercent() != null
                && item.getDiscountPercent().compareTo(BigDecimal.ZERO) > 0)
                ? item.getDiscountPercent().toPlainString() + "%"
                : "-";
        Label lDisc = col(disc, W_DISC);

        String total = item.getLineTotal() != null ? fmt(item.getLineTotal()) : "0.00";
        Label lTotal = col(total, W_TOTAL);

        detail.getChildren().addAll(lQty, lType, lPrice, lDisc, lTotal);
        block.getChildren().addAll(lName, detail);
        return block;
    }

    /** Fixed-width, right-aligned, monospace column label. */
    private Label col(String text, double width) {
        Label l = new Label(text);
        Styles.set(l, "receipt-mono", "align-center-right");
        l.setPrefWidth(width);
        l.setMinWidth(width);
        l.setMaxWidth(width);
        l.setAlignment(javafx.geometry.Pos.CENTER_RIGHT);
        return l;
    }

    // ── Actions ──────────────────────────────────────────────────────────────────

    @FXML
    private void handlePrint() {
        if (!AppConfig.getBool("print_enabled", true)) {
            log.info("Printing disabled in settings.");
            closeWindow();
            return;
        }

        printButton.setDisable(true);
        printButton.setText("Printing…");

        String configuredPrinter = AppConfig.get("thermal_printer_name", "");

        // Resolve pre-configured printer (fallback to default)
        Printer target = null;
        if (!configuredPrinter.isBlank()) {
            for (Printer p : Printer.getAllPrinters()) {
                if (p.getName().equalsIgnoreCase(configuredPrinter)) { target = p; break; }
            }
        }
        if (target == null) target = Printer.getDefaultPrinter();

        PrinterJob job = (target != null)
            ? PrinterJob.createPrinterJob(target)
            : PrinterJob.createPrinterJob();

        if (job == null) {
            printButton.setDisable(false);
            printButton.setText("Confirm & Print");
            return;
        }

        // Show OS print dialog — user can select printer + paper size
        boolean proceed = job.showPrintDialog(printButton.getScene().getWindow());
        if (!proceed) {
            printButton.setDisable(false);
            printButton.setText("Confirm & Print");
            return;
        }

        // Use hardware-minimum margins to maximise the receipt area
        Printer chosen = job.getPrinter();
        PageLayout layout = chosen.createPageLayout(
            Paper.A4, PageOrientation.PORTRAIT,
            Printer.MarginType.HARDWARE_MINIMUM);
        boolean ok = job.printPage(layout, previewPane);
        if (ok) job.endJob();

        // ESC/POS thermal path (only when paper size explicitly set to Thermal)
        String paperSize = AppConfig.get("print_paper_size", "A4");
        if (paperSize.startsWith("Thermal")) {
            try { printService.printReceipt(bill, configuredPrinter); }
            catch (Exception e) { log.warn("ESC/POS print skipped: {}", e.getMessage()); }
        }

        printed = true;
        closeWindow();
    }

    @FXML
    private void handleCancel() { closeWindow(); }

    public boolean isPrinted() { return printed; }

    private void closeWindow() {
        ((Stage) printButton.getScene().getWindow()).close();
    }

    // ── Helpers ──────────────────────────────────────────────────────────────────

    private String fmt(BigDecimal v) {
        return v == null ? "0.00" : String.format("%,.2f", v);
    }

    /** Adds spaces between each character for barcode text display. */
    private String spacedChars(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) {
            sb.append(c).append(' ');
        }
        return sb.toString().trim();
    }
}
