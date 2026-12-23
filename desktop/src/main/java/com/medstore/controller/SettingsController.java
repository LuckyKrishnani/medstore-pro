package com.medstore.controller;

import com.medstore.util.Styles;
import com.medstore.config.AppConfig;
import com.medstore.dao.SettingsDAO;
import com.medstore.remote.Remote;
import com.medstore.service.AuthService;
import com.medstore.service.PrintService;
import com.medstore.util.AlertUtil;
import com.medstore.util.SessionManager;
import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class SettingsController {

    private static final Logger log = LoggerFactory.getLogger(SettingsController.class);

    // ── Store info (shared by all branches, stored on the cloud server) ───────
    @FXML private TextField storeNameField;
    @FXML private TextField storeAddressField;
    @FXML private TextField storePhoneField;
    @FXML private TextField storeEmailField;
    @FXML private TextField gstinField;
    @FXML private TextField currencyField;
    @FXML private TextArea  receiptFooterArea;
    @FXML private Label     branchLabel;
    @FXML private TextField coldArchivePathField;

    // ── Cloud server ──────────────────────────────────────────────────────────
    @FXML private TextField apiUrlField;
    @FXML private Label     cloudStatusLabel;
    @FXML private javafx.scene.layout.VBox localBox;
    @FXML private Label     localInfoLabel;
    @FXML private javafx.scene.control.CheckBox localShareCheck;
    @FXML private javafx.scene.layout.VBox backupBox;
    @FXML private Label     backupInfoLabel;

    // ── Printer (local to this PC) ────────────────────────────────────────────
    @FXML private CheckBox         printEnabledCheck;
    @FXML private CheckBox         letterheadCheck;
    @FXML private TextField        letterheadTopField;
    @FXML private TextField        letterheadBottomField;
    @FXML private CheckBox         totalsBottomCheck;
    @FXML private TextField        plainBottomField;
    @FXML private ComboBox<String> printerCombo;
    @FXML private ComboBox<String> paperSizeCombo;
    @FXML private TextField        receiptWidthField;

    // ── Password change ───────────────────────────────────────────────────────
    @FXML private PasswordField currentPassField;
    @FXML private PasswordField newPassField;
    @FXML private PasswordField confirmPassField;

    @FXML private Label statusLabel;

    // Manager approval
    @FXML private javafx.scene.layout.VBox approvalSection;
    @FXML private Label         pinStatusLabel;
    @FXML private PasswordField pinPasswordField;
    @FXML private PasswordField pinField;
    @FXML private PasswordField pinConfirmField;
    @FXML private TextField     maxDiscountField;
    @FXML private TextField     posDiscountField;
    @FXML private Button        savePosDiscountBtn;
    @FXML private TextField     advanceTaxField;
    @FXML private Button        saveAdvanceTaxBtn;
    @FXML private Label         billScanStatusLabel;
    @FXML private PasswordField billScanKeyField;
    @FXML private ComboBox<String> billScanProviderBox;
    @FXML private ComboBox<String> billScanModelBox;
    @FXML private javafx.scene.layout.HBox billScanBaseUrlRow;
    @FXML private TextField     billScanBaseUrlField;
    @FXML private Button        fetchModelsBtn;
    @FXML private Label         billScanHelpLabel;
    @FXML private Button        saveBillScanKeyBtn;
    @FXML private Button        removeBillScanKeyBtn;
    @FXML private TextField     nearExpiryField;
    @FXML private TextField     returnDaysField;
    @FXML private Button        saveNearExpiryBtn;
    @FXML private Button        saveReturnDaysBtn;
    @FXML private TextField     hospWhtField, hospDueDaysField;
    @FXML private Button        saveHospBtn;
    @FXML private TextField     quoteDaysField;
    @FXML private TextField     quoteSignatoryField;
    @FXML private TextArea      quoteTermsArea;
    @FXML private Button        saveQuoteBtn;
    @FXML private Label         quoteNoteLabel;
    @FXML private Button        saveDiscountBtn;
    @FXML private Label         discountNoteLabel;


    // ── Appearance (this PC only) ─────────────────────────────────────────────
    @FXML private ToggleButton themeLight, themeDark, scale100, scale115, scale130;
    @FXML private Label        scaleNote;

    private void initAppearance() {
        ToggleGroup tg = new ToggleGroup();
        themeLight.setToggleGroup(tg);
        themeDark.setToggleGroup(tg);
        (com.medstore.util.Theme.isDark() ? themeDark : themeLight).setSelected(true);
        tg.selectedToggleProperty().addListener((o, was, now) -> {
            if (now == null) { was.setSelected(true); return; }      // keep one selected
            com.medstore.util.Theme.setDark(now == themeDark);
        });

        ToggleGroup sg = new ToggleGroup();
        ToggleButton[] btns = {scale100, scale115, scale130};
        int current = com.medstore.util.Theme.scalePercent();
        for (int i = 0; i < btns.length; i++) {
            btns[i].setToggleGroup(sg);
            btns[i].setUserData(com.medstore.util.Theme.SCALES[i]);
            if (com.medstore.util.Theme.SCALES[i] == current) btns[i].setSelected(true);
        }
        sg.selectedToggleProperty().addListener((o, was, now) -> {
            if (now == null) { was.setSelected(true); return; }
            int pct = (Integer) now.getUserData();
            com.medstore.util.Theme.setScalePercent(pct);
            scaleNote.setText(pct == current ? "  Applies the next time the app starts"
                                             : "  Saved — close and reopen the app to apply " + pct + "%");
            scaleNote.getStyleClass().remove("text-primary");
            if (pct != current) scaleNote.getStyleClass().add("text-primary");
        });
    }
    private final PrintService printService = new PrintService();
    private final AuthService  authService  = new AuthService();
    private final SettingsDAO  settingsDAO  = new SettingsDAO();

    @FXML
    public void initialize() {
        initAppearance();
        loadFromConfig();
        loadPrinters();
        apiUrlField.setText(AppConfig.getApiUrl());
        initLocalMode();
        loadStoreInfoFromServer();
        initApproval();
        initQuotation();
    }

    private void loadFromConfig() {
        storeNameField.setText(AppConfig.get("store_name", "MedStore Pro"));
        storeAddressField.setText(AppConfig.get("store_address", ""));
        storePhoneField.setText(AppConfig.get("store_phone", ""));
        storeEmailField.setText(AppConfig.get("store_email", ""));
        gstinField.setText(AppConfig.get("gstin", ""));
        currencyField.setText(AppConfig.get("currency_symbol", "Rs."));
        receiptFooterArea.setText(AppConfig.get("receipt_footer", "Thank you!"));
        String code = AppConfig.getActiveBranchCode();
        branchLabel.setText(SessionManager.branchLabel(code) + "   (set by your login)");
        coldArchivePathField.setText(AppConfig.getColdArchivePath());
    }

    /** Server values win over the local cache so every branch prints the same header. */
    private void loadStoreInfoFromServer() {
        new Thread(() -> {
            try {
                Map<String, String> s = settingsDAO.getAll();
                Platform.runLater(() -> {
                    setIfPresent(storeNameField,    s.get("store_name"));
                    setIfPresent(storeAddressField, s.get("store_address"));
                    setIfPresent(storePhoneField,   s.get("store_phone"));
                    setIfPresent(gstinField,        s.get("gstin"));
                    setIfPresent(currencyField,     s.get("currency_symbol"));
                    if (s.get("receipt_footer") != null) receiptFooterArea.setText(s.get("receipt_footer"));
                    maxDiscountField.setText(s.getOrDefault("max_discount_percent", "10"));
                    posDiscountField.setText(s.getOrDefault("pos_default_discount", "0"));
                    advanceTaxField.setText(s.getOrDefault("purchase_default_advance_tax", "0.5"));
                    nearExpiryField.setText(s.getOrDefault("near_expiry_days", "30"));
                    returnDaysField.setText(s.getOrDefault("return.days", "7"));
                    hospWhtField.setText(s.getOrDefault("hospital_wht_rate", "1"));
                    hospDueDaysField.setText(s.getOrDefault("hospital_max_due_days", "120"));
                    quoteDaysField.setText(s.getOrDefault(com.medstore.service.QuotationPrintService.KEY_VALID_DAYS, "15"));
                    String signatory = s.get(com.medstore.service.QuotationPrintService.KEY_SIGNATORY);
                    quoteSignatoryField.setText(signatory == null || signatory.isBlank() ? com.medstore.service.QuotationPrintService.DEFAULT_SIGNATORY : signatory);
                    String terms = s.get(com.medstore.service.QuotationPrintService.KEY_TERMS);
                    quoteTermsArea.setText(terms == null || terms.isBlank() ? com.medstore.service.QuotationPrintService.DEFAULT_TERMS : terms);
                });
            } catch (Exception e) {
                log.warn("Could not load store settings from server: {}", e.getMessage());
            }
        }, "settings-load").start();
    }

    private static void setIfPresent(TextField f, String v) { if (v != null) f.setText(v); }

    private void loadPrinters() {
        printEnabledCheck.setSelected(Boolean.parseBoolean(AppConfig.get("print_enabled", "true")));
        letterheadCheck.setSelected(Boolean.parseBoolean(AppConfig.get("print_on_letterhead", "false")));
        letterheadTopField.setText(AppConfig.get("letterhead.top.mm", "68"));
        letterheadBottomField.setText(AppConfig.get("letterhead.bottom.mm", "40"));
        totalsBottomCheck.setSelected(Boolean.parseBoolean(AppConfig.get("print.totals_at_bottom", "true")));
        plainBottomField.setText(AppConfig.get("plain.bottom.mm", "7"));
        paperSizeCombo.setItems(FXCollections.observableArrayList("A4", "A5", "Thermal 80mm", "Thermal 58mm"));
        paperSizeCombo.setValue(AppConfig.get("print_paper_size", "A4"));
        receiptWidthField.setText(AppConfig.get("printer.receipt.width", "48"));
        try {
            List<String> printers = printService.getAvailablePrinters();
            printerCombo.setItems(FXCollections.observableArrayList(printers));
            String saved = AppConfig.get("thermal_printer_name", "");
            if (!saved.isEmpty() && printers.contains(saved)) printerCombo.setValue(saved);
            else if (!printers.isEmpty()) printerCombo.setValue(printers.get(0));
        } catch (Exception e) {
            log.warn("Could not enumerate printers: {}", e.getMessage());
        }
    }

    @FXML
    private void handleSaveStoreInfo() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("store_name",      storeNameField.getText().trim());
        values.put("store_address",   storeAddressField.getText().trim());
        values.put("store_phone",     storePhoneField.getText().trim());
        values.put("gstin",           gstinField.getText().trim());
        values.put("currency_symbol", currencyField.getText().trim());
        values.put("receipt_footer",  receiptFooterArea.getText().trim());

        // Local cache (used by receipts when offline-printing headers)
        values.forEach(AppConfig::set);
        AppConfig.set("store_ntn", gstinField.getText().trim());   // what the hospital invoice prints
        AppConfig.set("store_email", storeEmailField.getText().trim());
        AppConfig.set("archive.cold.path", coldArchivePathField.getText().trim());

        new Thread(() -> {
            try {
                AppConfig.save();
                settingsDAO.putAll(values);
                Platform.runLater(() -> statusLabel.setText("Store info saved to the cloud server."));
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Save Error", e.getMessage()));
            }
        }, "settings-save").start();
    }

    // Manager approval PIN + discount limit

    private void initApproval() {
        boolean admin = SessionManager.role() != null && SessionManager.role().canApprove();
        approvalSection.setVisible(admin);
        approvalSection.setManaged(admin);
        if (!admin) return;
        boolean headOffice = SessionManager.can(com.medstore.model.Permission.SETTINGS_STORE);
        maxDiscountField.setDisable(!headOffice);
        saveDiscountBtn.setDisable(!headOffice);
        posDiscountField.setDisable(!headOffice);
        savePosDiscountBtn.setDisable(!headOffice);
        advanceTaxField.setDisable(!headOffice);
        saveAdvanceTaxBtn.setDisable(!headOffice);
        billScanKeyField.setDisable(!headOffice);
        billScanProviderBox.setDisable(!headOffice);
        billScanModelBox.setDisable(!headOffice);
        billScanBaseUrlField.setDisable(!headOffice);
        fetchModelsBtn.setDisable(!headOffice);
        saveBillScanKeyBtn.setDisable(!headOffice);
        removeBillScanKeyBtn.setDisable(!headOffice);
        loadBillScanStatus();
        nearExpiryField.setDisable(!headOffice);
        returnDaysField.setDisable(!headOffice);
        saveNearExpiryBtn.setDisable(!headOffice);
        saveReturnDaysBtn.setDisable(!headOffice);
        hospWhtField.setDisable(!headOffice);
        hospDueDaysField.setDisable(!headOffice);
        saveHospBtn.setDisable(!headOffice);
        discountNoteLabel.setText(headOffice
            ? "Applies to every branch. Admins are never limited."
            : "Set by the head office (applies to every branch).");
        if (maxDiscountField.getText().isBlank()) maxDiscountField.setText("10");
        new Thread(() -> {
            try {
                boolean has = new com.medstore.service.AccountService().hasApprovalPin();
                Platform.runLater(() -> { if (has) { pinStatusLabel.setText("Your approval PIN is set."); pinStatusLabel.setGraphic(null); }
                    else com.medstore.util.Icons.warn(pinStatusLabel, "You have not set an approval PIN yet."); });
            } catch (Exception e) {
                log.warn("Could not check approval PIN: {}", e.getMessage());
            }
        }, "pin-check").start();
    }

    @FXML
    private void handleSetPin() {
        String pass = pinPasswordField.getText(), pin = pinField.getText().trim();
        if (pass.isEmpty()) { AlertUtil.warn("Approval PIN", "Enter your login password."); return; }
        if (!pin.matches("\\d{4,8}")) { AlertUtil.warn("Approval PIN", "The PIN must be 4 to 8 digits."); return; }
        if (!pin.equals(pinConfirmField.getText().trim())) { AlertUtil.warn("Approval PIN", "The two PINs do not match."); return; }
        new Thread(() -> {
            try {
                new com.medstore.service.AccountService().setOwnApprovalPin(pass, pin);
                Platform.runLater(() -> {
                    pinPasswordField.clear(); pinField.clear(); pinConfirmField.clear();
                    pinStatusLabel.setText("Your approval PIN is set.");
                    statusLabel.setText("Approval PIN saved.");
                });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Approval PIN", e.getMessage()));
            }
        }, "pin-set").start();
    }

    @FXML
    private void handleSaveMaxDiscount() {
        String v = maxDiscountField.getText().trim();
        try {
            java.math.BigDecimal p = new java.math.BigDecimal(v);
            if (p.signum() < 0 || p.compareTo(java.math.BigDecimal.valueOf(100)) > 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            AlertUtil.warn("Discount limit", "Enter a percentage from 0 to 100."); return;
        }
        new Thread(() -> {
            try {
                settingsDAO.putAll(Map.of("max_discount_percent", v));
                Platform.runLater(() -> statusLabel.setText("Discount limit saved: " + v + "%"));
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Discount limit", e.getMessage()));
            }
        }, "discount-save").start();
    }

    @FXML
    private void handleSavePosDiscount() {
        String v = posDiscountField.getText().trim();
        if (v.isEmpty()) v = "0";
        java.math.BigDecimal p;
        try {
            p = new java.math.BigDecimal(v);
            if (p.signum() < 0 || p.compareTo(java.math.BigDecimal.valueOf(100)) > 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            AlertUtil.warn("Default discount", "Enter a percentage from 0 to 100."); return;
        }
        try {
            java.math.BigDecimal max = new java.math.BigDecimal(maxDiscountField.getText().trim());
            if (p.compareTo(max) > 0 && !AlertUtil.confirm("Default discount",
                    v + "% is above the max discount without approval (" + max.stripTrailingZeros().toPlainString()
                    + "%), so every POS bill will ask for a manager's approval.\n\nSave it anyway?")) return;
        } catch (NumberFormatException ignored) { }
        String value = p.stripTrailingZeros().toPlainString();
        new Thread(() -> {
            try {
                settingsDAO.putAll(Map.of("pos_default_discount", value));
                Platform.runLater(() -> statusLabel.setText("Default POS discount saved: " + value + "%"));
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Default discount", e.getMessage()));
            }
        }, "pos-discount-save").start();
    }

    @FXML
    private void handleSaveAdvanceTax() {
        String v = advanceTaxField.getText().trim();
        if (v.isEmpty()) v = "0";
        java.math.BigDecimal p;
        try {
            p = new java.math.BigDecimal(v);
            if (p.signum() < 0 || p.compareTo(java.math.BigDecimal.valueOf(100)) > 0) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            AlertUtil.warn("Advance Tax", "Enter a percentage from 0 to 100."); return;
        }
        String value = p.stripTrailingZeros().toPlainString();
        new Thread(() -> {
            try {
                settingsDAO.putAll(Map.of("purchase_default_advance_tax", value));
                Platform.runLater(() -> statusLabel.setText("Default purchase Advance Tax saved: " + value + "%"));
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Advance Tax", e.getMessage()));
            }
        }, "advance-tax-save").start();
    }

    // ── Bill scan (automatic reading) ──────────────────────────────────────────

    /** Reading services: the value saved on the server, and what the list shows. */
    private static final Map<String, String> BILL_SCAN_PROVIDERS = new LinkedHashMap<>();
    static {
        BILL_SCAN_PROVIDERS.put("gemini", "Google Gemini (free tier — key from aistudio.google.com)");
        BILL_SCAN_PROVIDERS.put("openai", "OpenAI-compatible (OpenRouter, Groq, OpenAI, Ollama…)");
        BILL_SCAN_PROVIDERS.put("claude", "Anthropic Claude (paid — key from console.anthropic.com)");
    }
    private boolean billScanUiReady;

    private void setupBillScanUi() {
        if (billScanUiReady) return;
        billScanUiReady = true;
        billScanProviderBox.setItems(FXCollections.observableArrayList(BILL_SCAN_PROVIDERS.values()));
        billScanProviderBox.setValue(BILL_SCAN_PROVIDERS.get("gemini"));
        billScanProviderBox.valueProperty().addListener((o, a, b) -> {
            billScanModelBox.getItems().clear();
            billScanModelBox.getEditor().clear();
            billScanModelBox.setValue(null);
            showBillScanProvider();
        });
        showBillScanProvider();
    }

    private String billScanProvider() {
        for (Map.Entry<String, String> e : BILL_SCAN_PROVIDERS.entrySet()) {
            if (e.getValue().equals(billScanProviderBox.getValue())) return e.getKey();
        }
        return "gemini";
    }

    /** Base URL only for OpenAI-compatible services; the help text says where the key comes from. */
    private void showBillScanProvider() {
        String p = billScanProvider();
        boolean openai = "openai".equals(p);
        billScanBaseUrlRow.setVisible(openai);
        billScanBaseUrlRow.setManaged(openai);
        billScanModelBox.setPromptText(switch (p) {
            case "gemini" -> "default: gemini-flash-latest";
            case "claude" -> "default: claude-opus-5-5";
            default -> "press Fetch models, pick one that reads images";
        });
        billScanHelpLabel.setText(switch (p) {
            case "gemini" -> "Get a free key: aistudio.google.com → Get API key → Create API key (a Google account, no card). "
                    + "The free tier has a daily limit; if it runs out, the bills wait and are read again later. Photos and PDFs both work.";
            case "openai" -> "Any service with the OpenAI chat API, e.g. OpenRouter (https://openrouter.ai/api/v1, has free models), "
                    + "Groq (https://api.groq.com/openai/v1), OpenAI (https://api.openai.com/v1). The model must read images. "
                    + "Photos only — send PDF bills as photos.";
            default -> "Most accurate, charged per bill to the Anthropic account. Photos and PDFs both work.";
        } + "  The key stays on the server and is never shown again. A person still checks every bill before it is saved.");
    }

    private void loadBillScanStatus() {
        setupBillScanUi();
        new Thread(() -> {
            Map<String, String> s;
            try { s = new com.medstore.service.PurchaseScanService().readerStatus(); }
            catch (Exception e) { s = null; }
            Map<String, String> status = s;
            Platform.runLater(() -> showBillScanStatus(status, true));
        }, "bill-scan-status").start();
    }

    private void showBillScanStatus(Map<String, String> status, boolean fillForm) {
        String source = status == null ? null : status.get("source");
        String provider = status == null ? "gemini" : status.getOrDefault("provider", "gemini");
        String model = status == null ? "" : status.getOrDefault("model", "");
        String name = BILL_SCAN_PROVIDERS.getOrDefault(provider, provider).replaceAll(" \\(.*", "");
        String text;
        String style;
        if ("server".equals(source)) {
            text = "ON — the server's own Claude key is used (set by head office on the server). Bills are read automatically.";
            style = "fg-success";
        } else if ("settings".equals(source)) {
            text = "ON — bills are read automatically by " + name + (model.isBlank() ? "" : " (" + model + ")")
                    + ". When it cannot be reached, the free offline reader of the PC is used instead.";
            style = "fg-success";
        } else if ("off".equals(source)) {
            text = "ON (free, offline) — each PC reads the bills itself with the text reader built into Windows: no key, no internet, "
                    + "nothing to pay. Clear printed bills read well; check pen marks and blurred photos. Optional: add an online service "
                    + "below for handwriting and difficult photos (the free reader is still used whenever it fails).";
            style = "fg-success";
        } else {
            text = "Could not check (no permission or server not reachable).";
            style = "text-muted";
        }
        billScanStatusLabel.setText(text);
        Styles.set(billScanStatusLabel, "text-sm", "fw-bold", style);
        removeBillScanKeyBtn.setVisible("settings".equals(source));
        removeBillScanKeyBtn.setManaged("settings".equals(source));
        if (fillForm && "settings".equals(source)) {
            billScanProviderBox.setValue(BILL_SCAN_PROVIDERS.get(provider));
            billScanBaseUrlField.setText(status.getOrDefault("baseUrl", ""));
            billScanModelBox.setValue(model.isBlank() ? null : model);
        }
    }

    private String billScanModel() {
        String m = billScanModelBox.getEditor().getText();
        if (m == null || m.isBlank()) m = billScanModelBox.getValue();
        return m == null ? "" : m.trim();
    }

    @FXML
    private void handleFetchModels() {
        String provider = billScanProvider();
        String key = billScanKeyField.getText() == null ? "" : billScanKeyField.getText().trim();
        String base = billScanBaseUrlField.getText();
        fetchModelsBtn.setDisable(true);
        statusLabel.setText("Fetching models…");
        new Thread(() -> {
            try {
                List<String> models = new com.medstore.service.PurchaseScanService().readerModels(provider, key, base);
                Platform.runLater(() -> {
                    fetchModelsBtn.setDisable(false);
                    String keep = billScanModel();
                    billScanModelBox.setItems(FXCollections.observableArrayList(models));
                    if (!keep.isEmpty()) billScanModelBox.setValue(keep);
                    statusLabel.setText("The key works — " + models.size() + " models found. Pick one and press Save.");
                    if (!models.isEmpty()) billScanModelBox.show();
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    fetchModelsBtn.setDisable(false);
                    statusLabel.setText("");
                    AlertUtil.error("Fetch models", e.getMessage());
                });
            }
        }, "bill-scan-models").start();
    }

    @FXML
    private void handleSaveBillScanKey() {
        String provider = billScanProvider();
        String key = billScanKeyField.getText() == null ? "" : billScanKeyField.getText().trim();
        String model = billScanModel();
        String base = billScanBaseUrlField.getText();
        saveBillScanKeyBtn.setDisable(true);
        new Thread(() -> {
            try {
                Map<String, String> status = new com.medstore.service.PurchaseScanService().saveReader(provider, key, model, base);
                Platform.runLater(() -> {
                    billScanKeyField.clear();
                    saveBillScanKeyBtn.setDisable(false);
                    showBillScanStatus(status, false);
                    statusLabel.setText("Bill reading saved — scanned bills will now be read automatically.");
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    saveBillScanKeyBtn.setDisable(false);
                    AlertUtil.error("Bill scan", e.getMessage());
                });
            }
        }, "bill-scan-key-save").start();
    }

    @FXML
    private void handleRemoveBillScanKey() {
        if (!AlertUtil.confirm("Bill scan", "Stop using the online reading service and remove the saved key?\n\n"
                + "Bills will then be read by each PC's own free offline reader.")) return;
        new Thread(() -> {
            try {
                Map<String, String> status = new com.medstore.service.PurchaseScanService().switchReaderOff();
                Platform.runLater(() -> {
                    showBillScanStatus(status, false);
                    statusLabel.setText("Online reading removed; bills are read by the free offline reader.");
                });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Bill scan", e.getMessage()));
            }
        }, "bill-scan-off").start();
    }

    @FXML
    private void handleSaveNearExpiry() {
        String v = nearExpiryField.getText().trim();
        try {
            int d = Integer.parseInt(v);
            if (d < 0 || d > 365) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            AlertUtil.warn("Near expiry", "Enter a number of days from 0 (no warning) to 365."); return;
        }
        new Thread(() -> {
            try {
                settingsDAO.putAll(Map.of("near_expiry_days", v));
                Platform.runLater(() -> statusLabel.setText("Near-expiry warning saved: " + v + " days"));
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Near expiry", e.getMessage()));
            }
        }, "near-expiry-save").start();
    }

    @FXML
    private void handleSaveReturnDays() {
        String v = returnDaysField.getText().trim();
        try {
            int d = Integer.parseInt(v);
            if (d < 0 || d > 365) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            AlertUtil.warn("Return period", "Enter a number of days from 0 (same day only) to 365."); return;
        }
        new Thread(() -> {
            try {
                settingsDAO.putAll(Map.of("return.days", v));
                Platform.runLater(() -> statusLabel.setText("Return period saved: " + v + " days after the bill date"));
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Return period", e.getMessage()));
            }
        }, "return-days-save").start();
    }

    // Quotation print settings (server, shared by all branches)

    private void initQuotation() {
        boolean headOffice = SessionManager.can(com.medstore.model.Permission.SETTINGS_STORE);
        for (javafx.scene.Node n : List.of(quoteDaysField, quoteSignatoryField, quoteTermsArea, saveQuoteBtn))
            n.setDisable(!headOffice);
        if (!headOffice) quoteNoteLabel.setText("Set by the head office (applies to every branch).");
        quoteTermsArea.setText(com.medstore.service.QuotationPrintService.DEFAULT_TERMS);
        quoteSignatoryField.setText(com.medstore.service.QuotationPrintService.DEFAULT_SIGNATORY);
    }

    @FXML
    private void handleSaveQuotation() {
        String days = quoteDaysField.getText().trim();
        try {
            int d = Integer.parseInt(days);
            if (d < 1 || d > 365) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            AlertUtil.warn("Quotation", "Enter a default validity from 1 to 365 days."); return;
        }
        Map<String, String> values = new LinkedHashMap<>();
        values.put(com.medstore.service.QuotationPrintService.KEY_VALID_DAYS, days);
        values.put(com.medstore.service.QuotationPrintService.KEY_SIGNATORY, quoteSignatoryField.getText().trim());
        values.put(com.medstore.service.QuotationPrintService.KEY_TERMS, quoteTermsArea.getText().trim());
        new Thread(() -> {
            try {
                settingsDAO.putAll(values);
                Platform.runLater(() -> statusLabel.setText("Quotation settings saved."));
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Quotation", e.getMessage()));
            }
        }, "quotation-settings-save").start();
    }

    @FXML
    private void handleSaveHospital() {
        String rate = hospWhtField.getText().trim(), days = hospDueDaysField.getText().trim();
        try {
            java.math.BigDecimal r = new java.math.BigDecimal(rate);
            int d = Integer.parseInt(days);
            if (r.signum() < 0 || r.compareTo(java.math.BigDecimal.valueOf(50)) > 0 || d < 1) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            AlertUtil.warn("Hospital settings", "Enter a tax rate from 0 to 50 and a number of days."); return;
        }
        new Thread(() -> {
            try {
                settingsDAO.putAll(Map.of("hospital_wht_rate", rate, "hospital_max_due_days", days));
                Platform.runLater(() -> statusLabel.setText("Hospital settings saved."));
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Hospital settings", e.getMessage()));
            }
        }, "hospital-settings-save").start();
    }

    // ── Cloud server ──────────────────────────────────────────────────────────

    @FXML
    private void handleTestCloud() {
        String url = apiUrlField.getText().trim();
        if (url.isEmpty()) { AlertUtil.warn("Server Address", "Enter the cloud server address first."); return; }
        cloudStatusLabel.setText("Testing…");
        Styles.set(cloudStatusLabel, "fs-12", "fw-bold", "fg-text-muted");
        new Thread(() -> {
            String previous = Remote.getBaseUrl();
            Remote.setBaseUrl(url);
            boolean ok = Remote.ping();
            Remote.setBaseUrl(previous);
            Platform.runLater(() -> {
                cloudStatusLabel.setText(ok ? "Server reachable" : "Server not reachable");
                Styles.set(cloudStatusLabel, "fs-12", "fw-bold", ok ? "fg-success" : "fg-danger");
            });
        }, "cloud-test").start();
    }

    // ── This PC only ───────────────────────────────────────────────────────────

    private void initLocalMode() {
        boolean local = AppConfig.isLocalMode();
        localBox.setVisible(local);
        localBox.setManaged(local);
        if (!local) return;
        boolean share = com.medstore.local.LocalServer.sharesWithOtherPcs();
        localShareCheck.setSelected(share);
        java.util.List<String> addrs = com.medstore.local.LocalServer.networkAddresses();
        localInfoLabel.setText("This PC runs MedStore itself (This PC only). Its data is in "
                + com.medstore.local.LocalServer.home() + ".\n"
                + (share ? (addrs.isEmpty() ? "This PC is not on a shop network right now."
                                            : "Other PCs in this shop choose \"Connect to a MedStore server\" and type: "
                                              + String.join("  or  ", addrs)
                                              + "\nThis PC must be on, with MedStore open, while they work.")
                         : "Only this PC can use it. Tick the box below to let the other PCs in this shop connect."));
        // Backup / restore: the Branch Head (owner) only
        boolean owner = SessionManager.can(com.medstore.model.Permission.SETTINGS_STORE);
        backupBox.setVisible(owner);
        backupBox.setManaged(owner);
        showBackupInfo();
    }

    private void showBackupInfo() {
        String last = "none yet";
        try {
            var autos = com.medstore.local.LocalBackup.autoBackups();
            if (!autos.isEmpty()) {
                var t = java.nio.file.Files.getLastModifiedTime(autos.get(0)).toInstant()
                        .atZone(java.time.ZoneId.systemDefault()).toLocalDateTime();
                last = t.format(java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a"));
            }
        } catch (Exception ignored) { }
        backupInfoLabel.setText("Updates never delete your data. A safety copy is saved automatically before every update "
                + "and once a day (the last " + com.medstore.local.LocalBackup.KEEP_AUTO + " are kept). Last automatic copy: " + last + ".\n"
                + "To move this shop to another PC or laptop: Back up now, copy the file (USB / Google Drive), install MedStore "
                + "there, choose \"This PC only\" and then \"Restore a backup\".");
    }

    @FXML
    private void handleBackupNow() {
        javafx.stage.FileChooser fc = new javafx.stage.FileChooser();
        fc.setTitle("Save MedStore backup");
        fc.setInitialFileName(com.medstore.local.LocalBackup.suggestedName());
        fc.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("MedStore backup (*.zip)", "*.zip"));
        java.io.File docs = new java.io.File(System.getProperty("user.home"), "Documents");
        if (docs.isDirectory()) fc.setInitialDirectory(docs);
        java.io.File f = fc.showSaveDialog(backupBox.getScene().getWindow());
        if (f == null) return;
        if (!AlertUtil.confirm("Back up now", "MedStore pauses for a few seconds while the backup is saved. "
                + "Finish any bill you are making first.\n\nContinue?")) return;
        runBusy("Backup", status -> {
            com.medstore.local.LocalServer.backupNow(f.toPath(), status);
            return "Backup saved:\n" + f + "\n(" + (java.nio.file.Files.size(f.toPath()) / (1024 * 1024)) + " MB)\n\n"
                    + "Keep a copy off this PC too (USB or Google Drive).";
        }, false);
    }

    @FXML
    private void handleRestore() {
        javafx.stage.FileChooser fc = new javafx.stage.FileChooser();
        fc.setTitle("Choose a MedStore backup");
        fc.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("MedStore backup (*.zip)", "*.zip"));
        java.io.File f = fc.showOpenDialog(backupBox.getScene().getWindow());
        if (f == null) return;
        java.util.Properties info;
        try { info = com.medstore.local.LocalBackup.describe(f.toPath()); }
        catch (Exception e) { AlertUtil.error("Restore", e.getMessage()); return; }
        if (!AlertUtil.confirm("Restore from a backup",
                "Backup of \"" + info.getProperty("branch.name", "?") + "\", made " + info.getProperty("created", "?").replace('T', ' ')
                + " (MedStore " + info.getProperty("app.version", "?") + ").\n\n"
                + "ALL data on this PC will be replaced by this backup. The data that is here now is saved first "
                + "in the backups folder, so this can be undone.\n\nMedStore closes when it is done; open it again and log in "
                + "with the user IDs and passwords of the backup.\n\nRestore now?")) return;
        runBusy("Restore", status -> {
            com.medstore.local.LocalServer.restoreAndStop(f.toPath(), status);
            return "The backup is restored. MedStore will close now — open it again.";
        }, true);
    }

    @FXML
    private void handleOpenBackups() {
        try {
            java.nio.file.Path dir = com.medstore.local.LocalBackup.backupsDir();
            java.nio.file.Files.createDirectories(dir);
            new ProcessBuilder("explorer.exe", dir.toString()).start();
        } catch (Exception e) {
            AlertUtil.info("Backups folder", com.medstore.local.LocalBackup.backupsDir().toString());
        }
    }

    interface BusyJob { String run(java.util.function.Consumer<String> status) throws Exception; }

    /** Runs a backup / restore off the screen thread with a small "please wait" window. */
    private void runBusy(String title, BusyJob job, boolean exitAfter) {
        javafx.stage.Stage busy = new javafx.stage.Stage();
        busy.initOwner(backupBox.getScene().getWindow());
        busy.initModality(javafx.stage.Modality.APPLICATION_MODAL);
        busy.setTitle(title);
        Label msg = new Label("Please wait …");
        msg.setWrapText(true);
        javafx.scene.layout.VBox box = new javafx.scene.layout.VBox(14, new javafx.scene.control.ProgressIndicator(), msg);
        box.setAlignment(javafx.geometry.Pos.CENTER);
        box.setStyle("-fx-padding: 24;");
        busy.setScene(new javafx.scene.Scene(box, 380, 180));
        busy.setOnCloseRequest(javafx.event.Event::consume);
        busy.show();
        Thread t = new Thread(() -> {
            try {
                String done = job.run(s -> Platform.runLater(() -> msg.setText(s)));
                Platform.runLater(() -> {
                    busy.close();
                    AlertUtil.info(title, done);
                    showBackupInfo();
                    if (exitAfter) { Platform.exit(); System.exit(0); }
                });
            } catch (Exception e) {
                log.error(title + " failed", e);
                Platform.runLater(() -> {
                    busy.close();
                    AlertUtil.error(title, e.getMessage()
                            + (exitAfter ? "\n\nMedStore will close; open it again." : ""));
                    if (exitAfter) { Platform.exit(); System.exit(0); }
                });
            }
        }, "backup-" + title.toLowerCase());
        t.setDaemon(true);
        t.start();
    }

    @FXML
    private void handleLocalShare() {
        try {
            com.medstore.local.LocalServer.setShare(localShareCheck.isSelected());
            initLocalMode();
            AlertUtil.info("This PC only", "Saved. Close MedStore and open it again for this to take effect."
                    + (localShareCheck.isSelected() ? "\nIf Windows asks, allow MedStore (Java) on private networks." : ""));
        } catch (Exception e) { AlertUtil.error("Save Error", e.getMessage()); }
    }

    @FXML
    private void handleChangeMode() {
        if (!AlertUtil.confirm("Change how this PC connects",
                "MedStore will ask again at the next start: This PC only, or connect to a server.\n"
                + "Nothing is deleted: the data on this PC (or on your server) stays. Continue?")) return;
        AppConfig.setMode("choose");
        try {
            AppConfig.save();
            AlertUtil.info("Change how this PC connects", "Close MedStore and open it again to choose.");
        } catch (Exception e) { AlertUtil.error("Save Error", e.getMessage()); }
    }

    @FXML
    private void handleSaveCloud() {
        String url = apiUrlField.getText().trim();
        if (url.isEmpty()) { AlertUtil.warn("Server Address", "Enter the cloud server address first."); return; }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            AlertUtil.warn("Server Address", "The address must start with https:// (or http:// for a local test server).");
            return;
        }
        AppConfig.setApiUrl(url);
        try {
            AppConfig.save();
            statusLabel.setText("Server address saved. Log out and log in again to use it.");
        } catch (Exception e) { AlertUtil.error("Save Error", e.getMessage()); }
    }

    @FXML
    private void handleSavePrinter() {
        String printer = printerCombo.getValue();
        AppConfig.set("thermal_printer_name",  printer != null ? printer : "");
        AppConfig.set("print_enabled",         String.valueOf(printEnabledCheck.isSelected()));
        AppConfig.set("print_on_letterhead",   String.valueOf(letterheadCheck.isSelected()));
        AppConfig.set("letterhead.top.mm",     letterheadTopField.getText().trim().isEmpty() ? "68" : letterheadTopField.getText().trim());
        AppConfig.set("letterhead.bottom.mm",  letterheadBottomField.getText().trim().isEmpty() ? "40" : letterheadBottomField.getText().trim());
        AppConfig.set("print.totals_at_bottom", String.valueOf(totalsBottomCheck.isSelected()));
        AppConfig.set("plain.bottom.mm",       plainBottomField.getText().trim().matches("\\d+(\\.\\d+)?") ? plainBottomField.getText().trim() : "7");
        AppConfig.set("print_paper_size",      paperSizeCombo.getValue() != null ? paperSizeCombo.getValue() : "A4");
        try {
            String width = receiptWidthField.getText().trim();
            Integer.parseInt(width); // validate
            AppConfig.set("printer.receipt.width", width);
        } catch (NumberFormatException ignored) {}
        try {
            AppConfig.save();
            statusLabel.setText("Printer settings saved. Printing " +
                (printEnabledCheck.isSelected() ? "ENABLED" : "DISABLED") + ".");
        } catch (Exception e) { AlertUtil.error("Save Error", e.getMessage()); }
    }

    @FXML
    private void handleRefreshPrinters() {
        loadPrinters();
        statusLabel.setText("Printer list refreshed.");
    }

    @FXML
    private void handleTestPrint() {
        String printer = printerCombo.getValue();
        if (printer == null || printer.isBlank()) {
            AlertUtil.warn("No Printer", "Please select a printer first."); return;
        }
        try {
            // Send a test page via JavaFX PrinterJob
            javafx.print.Printer found = null;
            for (javafx.print.Printer p : javafx.print.Printer.getAllPrinters()) {
                if (p.getName().equalsIgnoreCase(printer)) { found = p; break; }
            }
            if (found == null) found = javafx.print.Printer.getDefaultPrinter();
            if (found == null) { AlertUtil.warn("Test Print", "No printer available."); return; }

            javafx.print.PrinterJob job = javafx.print.PrinterJob.createPrinterJob(found);
            if (job != null && job.showPrintDialog(null)) {
                // Print a test label node
                javafx.scene.control.Label testNode = new javafx.scene.control.Label(
                    "TEST PRINT\nDarshan Medical Store\nPrinter: " + found.getName() + "\nOK");
                Styles.set(testNode, "fs-16", "fw-bold", "pad-20");
                boolean ok = job.printPage(testNode);
                if (ok) { job.endJob(); statusLabel.setText("Test page sent to: " + found.getName()); }
                else    { statusLabel.setText("Test print failed."); }
            }
        } catch (Exception e) {
            AlertUtil.error("Test Print Error", e.getMessage());
        }
    }

    @FXML
    private void handleChangePassword() {
        String current = currentPassField.getText();
        String newPass = newPassField.getText();
        String confirm = confirmPassField.getText();

        if (current.isEmpty() || newPass.isEmpty()) {
            AlertUtil.warn("Validation", "Current and new password are required."); return;
        }
        if (!newPass.equals(confirm)) {
            AlertUtil.warn("Validation", "New passwords do not match."); return;
        }
        if (newPass.length() < 6) {
            AlertUtil.warn("Validation", "Password must be at least 6 characters."); return;
        }

        new Thread(() -> {
            try {
                authService.changeOwnPassword(current, newPass);
                Platform.runLater(() -> {
                    statusLabel.setText("Password changed.");
                    currentPassField.clear(); newPassField.clear(); confirmPassField.clear();
                });
            } catch (Exception e) {
                Platform.runLater(() -> AlertUtil.error("Password Not Changed", e.getMessage()));
            }
        }, "change-pass").start();
    }
}
