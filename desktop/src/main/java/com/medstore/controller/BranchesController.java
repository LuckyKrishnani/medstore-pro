package com.medstore.controller;

import com.medstore.config.AppConfig;
import com.medstore.dao.BranchDAO;
import com.medstore.dao.ReportsDAO;
import com.medstore.model.Branch;
import com.medstore.model.User;
import com.medstore.service.AccountService;
import com.medstore.util.AlertUtil;
import com.medstore.util.SessionManager;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.control.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import javafx.beans.value.ObservableValue;
import javafx.util.Callback;

/**
 * Branch management + branch comparison. Only the head-office (main branch)
 * admin opens this screen; the server enforces the same rule.
 */
public class BranchesController {

    private static final Logger log = LoggerFactory.getLogger(BranchesController.class);

    @FXML private Label statusLabel;

    @FXML private TableView<Branch>            branchTable;
    @FXML private TableColumn<Branch, String>  colCode, colName, colAddress, colPhone, colMain, colActive;

    @FXML private TextField codeField, nameField, addressField, phoneField, gstinField;
    @FXML private CheckBox  activeCheck;

    @FXML private TextField     adminIdField, adminNameField;
    @FXML private PasswordField adminPassField;

    @FXML private DatePicker fromDate, toDate;
    @FXML private TableView<Map<String, Object>>           compareTable;
    @FXML private TableColumn<Map<String, Object>, String> cmpBranch, cmpBills, cmpSales, cmpDiscount,
                                                           cmpReturns, cmpPurchases, cmpStock, cmpLow;
    @FXML private Label totalLabel;

    private final BranchDAO      branchDAO  = new BranchDAO();
    private final ReportsDAO     reportsDAO = new ReportsDAO();
    private final AccountService accounts   = new AccountService();

    /** null = new branch; otherwise the code being edited. */
    private String editingCode;

    @FXML
    public void initialize() {
        colCode.setCellValueFactory(c -> str(c.getValue().getCode()));
        colName.setCellValueFactory(c -> str(c.getValue().getName()));
        colAddress.setCellValueFactory(c -> str(c.getValue().getAddress()));
        colPhone.setCellValueFactory(c -> str(c.getValue().getPhone()));
        colMain.setCellValueFactory(c -> str(c.getValue().isMain() ? "Main" : ""));
        colActive.setCellValueFactory(c -> str(c.getValue().isActive() ? "Yes" : "No"));
        branchTable.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> fillForm(b));

        String cur = AppConfig.get("currency_symbol", "Rs.") + " ";
        cmpBranch.setCellValueFactory(c -> str(c.getValue().get("branch_code") + " — " + c.getValue().get("branch_name")
                + (truthy(c.getValue().get("is_main")) ? " (Main)" : "")));
        cmpBills.setCellValueFactory(c -> str(String.valueOf(dec(c.getValue().get("bill_count")).longValue())));
        cmpSales.setCellValueFactory(money(cur, "total_sales"));
        cmpDiscount.setCellValueFactory(money(cur, "total_discount"));
        cmpReturns.setCellValueFactory(money(cur, "sale_return_total"));
        cmpPurchases.setCellValueFactory(money(cur, "purchase_total"));
        cmpStock.setCellValueFactory(money(cur, "stock_value"));
        cmpLow.setCellValueFactory(c -> str(String.valueOf(dec(c.getValue().get("low_stock_count")).longValue())));

        LocalDate today = LocalDate.now();
        fromDate.setValue(today.withDayOfMonth(1));
        toDate.setValue(today);

        if (!SessionManager.canViewAllBranches()) {
            statusLabel.setText("Read-only: only the head-office admin can manage branches.");
        }
        handleRefresh();
        handleCompare();
        initVersions();
    }

    // ── Branch list ───────────────────────────────────────────────────────────

    @FXML
    private void handleRefresh() {
        runAsync("branches-load", () -> {
            List<Branch> list = branchDAO.findAll();
            Platform.runLater(() -> {
                branchTable.setItems(FXCollections.observableArrayList(list));
                SessionManager.setBranches(list);
            });
        });
    }

    private void fillForm(Branch b) {
        if (b == null) return;
        editingCode = b.getCode();
        codeField.setText(b.getCode());
        codeField.setDisable(true);
        nameField.setText(nz(b.getName()));
        addressField.setText(nz(b.getAddress()));
        phoneField.setText(nz(b.getPhone()));
        gstinField.setText(nz(b.getGstin()));
        activeCheck.setSelected(b.isActive());
        activeCheck.setDisable(b.isMain());
    }

    @FXML
    private void handleClearForm() {
        editingCode = null;
        branchTable.getSelectionModel().clearSelection();
        codeField.setDisable(false);
        activeCheck.setDisable(false);
        for (TextField f : List.of(codeField, nameField, addressField, phoneField, gstinField)) f.clear();
        activeCheck.setSelected(true);
        codeField.requestFocus();
    }

    @FXML
    private void handleSaveBranch() {
        String code = codeField.getText().trim().toUpperCase();
        String name = nameField.getText().trim();
        if (!code.matches("[A-Z0-9_-]{2,20}")) {
            AlertUtil.warn("Branch Code", "Use 2–20 letters/digits, e.g. BR002."); return;
        }
        if (name.isEmpty()) { AlertUtil.warn("Branch Name", "Enter the branch name."); return; }

        Branch b = new Branch(code, name, false);
        b.setAddress(addressField.getText().trim());
        b.setPhone(phoneField.getText().trim());
        b.setGstin(gstinField.getText().trim());
        b.setActive(activeCheck.isSelected());
        boolean isNew = editingCode == null;

        runAsync("branch-save", () -> {
            if (isNew) branchDAO.insert(b); else branchDAO.update(b);
            Platform.runLater(() -> {
                statusLabel.setText((isNew ? "Branch created: " : "Branch updated: ") + code);
                handleRefresh();
                if (isNew) handleClearForm();
            });
        });
    }

    @FXML
    private void handleCreateAdmin() {
        Branch b = branchTable.getSelectionModel().getSelectedItem();
        if (b == null) { AlertUtil.warn("Select Branch", "Select a branch in the table first."); return; }
        String id   = adminIdField.getText().trim().toUpperCase();
        String name = adminNameField.getText().trim();
        String pass = adminPassField.getText();
        if (id.isEmpty() || name.isEmpty()) { AlertUtil.warn("Branch Admin", "Login ID and full name are required."); return; }
        if (pass.length() < 6) { AlertUtil.warn("Branch Admin", "Password must be at least 6 characters."); return; }

        runAsync("branch-admin", () -> {
            User u = accounts.createBranchAdmin(b.getCode(), id, name, pass);
            Platform.runLater(() -> {
                adminIdField.clear(); adminNameField.clear(); adminPassField.clear();
                AlertUtil.info("Branch Admin Created",
                        "Login ID: " + u.getUserId() + "\nBranch: " + b.getCode() +
                        "\n\nGive these details to the branch manager. They should change the password after the first login.");
            });
        });
    }

    // ── Comparison ────────────────────────────────────────────────────────────

    @FXML
    private void handleCompare() {
        LocalDate from = fromDate.getValue(), to = toDate.getValue();
        if (from == null || to == null || to.isBefore(from)) {
            AlertUtil.warn("Dates", "Choose a valid From / To range."); return;
        }
        runAsync("branch-compare", () -> {
            List<Map<String, Object>> rows = reportsDAO.getBranchComparison(from.atStartOfDay(), to.plusDays(1).atStartOfDay());
            BigDecimal sales = BigDecimal.ZERO, stock = BigDecimal.ZERO;
            for (Map<String, Object> r : rows) {
                sales = sales.add(dec(r.get("total_sales")));
                stock = stock.add(dec(r.get("stock_value")));
            }
            String cur = AppConfig.get("currency_symbol", "Rs.") + " ";
            String total = rows.size() + " branch(es)   •   Total sales " + cur + fmt(sales)
                    + "   •   Total stock value " + cur + fmt(stock);
            Platform.runLater(() -> {
                compareTable.setItems(FXCollections.observableArrayList(rows));
                totalLabel.setText(total);
            });
        });
    }

    // ── helpers ───────────────────────────────────────────────────────────────


    // ── App versions ─────────────────────────────────────────────────────────

    @FXML private TableView<com.medstore.update.AppRelease>           releaseTable;
    @FXML private TableColumn<com.medstore.update.AppRelease, String> relVersion, relDate, relMin, relRollout, relStatus, relNotes;
    @FXML private TableView<com.medstore.update.AppClient>            pcTable;
    @FXML private TableColumn<com.medstore.update.AppClient, String>  pcBranch, pcName, pcVersion, pcUser, pcSeen;
    @FXML private Label versionSummary;

    private final com.medstore.dao.AppReleaseDAO releaseDAO = new com.medstore.dao.AppReleaseDAO();

    private void initVersions() {
        relVersion.setCellValueFactory(c -> str(c.getValue().version));
        relDate.setCellValueFactory(c -> str(c.getValue().releaseDate));
        relMin.setCellValueFactory(c -> str(c.getValue().minVersion));
        relRollout.setCellValueFactory(c -> str(c.getValue().getRollout()));
        relStatus.setCellValueFactory(c -> str(c.getValue().getStatus()));
        relNotes.setCellValueFactory(c -> str(nz(c.getValue().notesEn).replace('\n', ' ')));
        pcBranch.setCellValueFactory(c -> str(c.getValue().branchCode));
        pcName.setCellValueFactory(c -> str(c.getValue().pcName == null || c.getValue().pcName.isBlank()
                ? c.getValue().pcId.substring(0, Math.min(8, c.getValue().pcId.length())) : c.getValue().pcName));
        pcVersion.setCellValueFactory(c -> str(c.getValue().version));
        pcUser.setCellValueFactory(c -> str(c.getValue().userId));
        pcSeen.setCellValueFactory(c -> str(c.getValue().lastSeen));
        loadVersions();
    }

    private void loadVersions() {
        runAsync("versions-load", () -> {
            List<com.medstore.update.AppRelease> rel = releaseDAO.findAll();
            List<com.medstore.update.AppClient> pcs = releaseDAO.findClients();
            Map<String, Map<String, Long>> byBranch = new java.util.TreeMap<>();
            for (com.medstore.update.AppClient p : pcs)
                byBranch.computeIfAbsent(nz(p.branchCode), k -> new java.util.TreeMap<>())
                        .merge(nz(p.version), 1L, Long::sum);
            StringBuilder sb = new StringBuilder();
            byBranch.forEach((b, v) -> sb.append(sb.length() == 0 ? "" : "   •   ").append(b.isEmpty() ? "(no branch yet)" : b)
                    .append(": ").append(v.entrySet().stream().map(e -> e.getKey() + " × " + e.getValue())
                    .collect(java.util.stream.Collectors.joining(", "))));
            Platform.runLater(() -> {
                releaseTable.setItems(FXCollections.observableArrayList(rel));
                pcTable.setItems(FXCollections.observableArrayList(pcs));
                versionSummary.setText(sb.length() == 0 ? "No PC has reported its version yet." : sb.toString());
            });
        });
    }

    private com.medstore.update.AppRelease selectedRelease() {
        com.medstore.update.AppRelease r = releaseTable.getSelectionModel().getSelectedItem();
        if (r == null) AlertUtil.warn("App versions", "Select a release first.");
        return r;
    }

    @FXML
    private void handleRescanReleases() {
        runAsync("releases-scan", () -> {
            int n = releaseDAO.rescan();
            Platform.runLater(() -> statusLabel.setText(n == 0 ? "No new releases found." : n + " new release(s) added."));
            loadVersions();
        });
    }

    @FXML
    private void handleRollout() {
        com.medstore.update.AppRelease r = selectedRelease();
        if (r == null) return;
        TextInputDialog d = new TextInputDialog(nz(r.rollout));
        d.setTitle("Rollout");
        d.setHeaderText("Branches that get " + r.version + "\nBranch codes separated by commas (e.g. BR001). Leave empty for every branch.");
        d.showAndWait().ifPresent(v -> runAsync("release-rollout", () -> { releaseDAO.setRollout(r.version, v); loadVersions(); }));
    }

    @FXML
    private void handleMinVersion() {
        com.medstore.update.AppRelease r = selectedRelease();
        if (r == null) return;
        TextInputDialog d = new TextInputDialog(nz(r.minVersion));
        d.setTitle("Minimum version");
        d.setHeaderText("PCs below this version are told to update before they can work.\nLeave empty for no minimum.");
        d.showAndWait().ifPresent(v -> runAsync("release-min", () -> { releaseDAO.setMinVersion(r.version, v); loadVersions(); }));
    }

    @FXML
    private void handleToggleRelease() {
        com.medstore.update.AppRelease r = selectedRelease();
        if (r == null) return;
        String q = r.active
                ? "Withdraw " + r.version + "? PCs that have it go back to the previous version the next time they open MedStore."
                : "Offer " + r.version + " again?";
        if (!AlertUtil.confirm("Release " + r.version, q)) return;
        runAsync("release-toggle", () -> { releaseDAO.setActive(r.version, !r.active); loadVersions(); });
    }

    private interface Work { void run() throws Exception; }

    private void runAsync(String name, Work w) {
        new Thread(() -> {
            try { w.run(); }
            catch (Exception e) {
                log.warn("{} failed: {}", name, e.getMessage());
                Platform.runLater(() -> AlertUtil.error("Branches", e.getMessage()));
            }
        }, name).start();
    }

    private static Callback<TableColumn.CellDataFeatures<Map<String, Object>, String>, ObservableValue<String>>
            money(String cur, String key) {
        return c -> str(cur + fmt(dec(c.getValue().get(key))));
    }

    private static SimpleStringProperty str(String s) { return new SimpleStringProperty(s == null ? "" : s); }

    private static String nz(String s) { return s == null ? "" : s; }

    private static boolean truthy(Object o) {
        if (o instanceof Boolean b) return b;
        if (o instanceof Number n) return n.intValue() != 0;
        return o != null && ("true".equalsIgnoreCase(o.toString()) || "1".equals(o.toString()));
    }

    private static BigDecimal dec(Object o) {
        if (o == null) return BigDecimal.ZERO;
        if (o instanceof BigDecimal b) return b;
        try { return new BigDecimal(o.toString()); } catch (NumberFormatException e) { return BigDecimal.ZERO; }
    }

    private static String fmt(BigDecimal v) { return String.format("%,.2f", v); }
}
