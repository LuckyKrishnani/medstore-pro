package com.medstore.controller;

import com.medstore.util.Styles;
import com.medstore.config.AppConfig;
import com.medstore.dao.CounterClosingDAO;
import com.medstore.dao.ReportsDAO;
import com.medstore.model.CounterClosing;
import com.medstore.service.UdharReminderService;
import com.medstore.util.AlertUtil;
import com.medstore.util.FxmlLoader;
import com.medstore.util.SessionManager;
import javafx.application.Platform;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.fxml.FXML;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.format.DateTimeFormatter;
import java.util.Map;

public class AdminDashboardController {

    private static final Logger log = LoggerFactory.getLogger(AdminDashboardController.class);

    // ── Summary cards ──────────────────────────────────────────────────────────
    @FXML private Label todaySalesLabel;
    @FXML private Label monthSalesLabel;
    @FXML private Label cashBalanceLabel;
    @FXML private Label todayBillsLabel;
    @FXML private Label lowStockLabel;
    @FXML private Label expiringSoonLabel;    // topbar notification badge
    @FXML private Label expirySoonCardLabel;  // alert card
    @FXML private Label expiredHintLabel;
    @FXML private Label welcomeLabel;
    @FXML private Label branchLabel;
    @FXML private ComboBox<com.medstore.model.Branch> viewBranchCombo;
    @FXML private Button branchesBtn;

    // ── Page header, deltas, alert cards ───────────────────────────────────────
    @FXML private Label greetingLabel, dateLabel, updatedLabel;
    @FXML private Label todayDeltaLabel, billsDeltaLabel, monthDeltaLabel;
    @FXML private Label udharCountLabel, udharAmountLabel;
    @FXML private VBox todayCard, billsCard;
    @FXML private HBox lowStockCard, expiryCard, udharCard;

    // ── Chart and lists ────────────────────────────────────────────────────────
    @FXML private VBox trendPanel, topPanel, topSellingBox, counterBox;
    @FXML private StackPane chartHolder;
    @FXML private Label weekTotalLabel;

    // ── Content area ───────────────────────────────────────────────────────────
    @FXML private StackPane contentArea;

    private final ReportsDAO          reportsDAO       = new ReportsDAO();
    private final CounterClosingDAO   counterDAO       = new CounterClosingDAO();
    private final UdharReminderService reminderService = new UdharReminderService();

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd-MMM-yyyy");
    private static final DateTimeFormatter DT_FMT   = DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm");

    @FXML private Label versionLabel;
    @FXML private javafx.scene.image.ImageView brandLogo;
    @FXML private BorderPane shellRoot;
    @FXML private VBox sidebarNav;
    @FXML private Label pageTitle;
    @FXML private Label roleLabel;
    @FXML private Button homeButton;
    @FXML private VBox monthCard;
    @FXML private VBox cashCard;
    @FXML private HBox hospitalCard;
    @FXML private Label hospitalDuesLabel, hospitalDetailLabel;
    @FXML private HBox counterHeader;
    @FXML private VBox counterPanel;

    private com.medstore.util.Shell shell;

    @FXML
    public void initialize() {
        versionLabel.setText(com.medstore.util.AppVersion.label() + "  •  MedStore Pro");
        welcomeLabel.setText(SessionManager.getCurrentUser().getFullName());
        com.medstore.model.UserRole role = SessionManager.role();
        roleLabel.setText(role.label() + " · " + AppConfig.getActiveBranchCode());
        branchLabel.setText(SessionManager.branchLabel(AppConfig.getActiveBranchCode()));

        com.medstore.util.StoreInfo.syncInBackground();   // receipts and invoices print the server's store details
        com.medstore.util.StoreLogo.apply(brandLogo);
        shell = new com.medstore.util.Shell(shellRoot, pageTitle, "Dashboard");
        com.medstore.util.UpdateService.install(shellRoot, AppConfig.getActiveBranchCode());
        shell.setAdminHome(true);
        applyRole();
        shell.registerNav(sidebarNav);
        shell.setHomeButton(homeButton);
        shell.setOnHome(this::refreshDashboard);
        setupHeadOfficeControls();
        String first = SessionManager.getCurrentUser().getFullName();
        if (first != null && !first.isBlank()) first = first.trim().split("\\s+")[0];
        int hour = java.time.LocalTime.now().getHour();
        greetingLabel.setText((hour < 12 ? "Good morning" : hour < 17 ? "Good afternoon" : "Good evening")
                + (first == null || first.isBlank() ? "" : ", " + first));
        refreshDashboard();

        // Salesmen start at the till, the Order Registerer at the branch requirements.
        if (role == com.medstore.model.UserRole.SALESMAN) Platform.runLater(this::openBilling);
        else if (role == com.medstore.model.UserRole.ORDER_REGISTERER) Platform.runLater(this::openSmartOrders);
        else if (role == com.medstore.model.UserRole.HOSPITAL_OPERATOR) Platform.runLater(this::openHospitalBilling);

        // Wire keyboard shortcuts once the scene is available
        contentArea.sceneProperty().addListener((obs, oldScene, newScene) -> {
            if (newScene != null) setupKeyboardShortcuts(newScene);
        });

        // Check for monthly Udhar reminders after a short delay (let dashboard load first)
        new Thread(() -> {
            try {
                Thread.sleep(2500);
                if (reminderService.shouldSendReminder()) {
                    var due = reminderService.getOutstandingCustomers();
                    if (!due.isEmpty()) {
                        Platform.runLater(() -> AlertUtil.info(
                            "Monthly Udhar Reminders",
                            due.size() + " customer(s) have outstanding dues this month.\n"
                            + "Open the Udhar screen to send WhatsApp payment reminders."));
                    }
                }
            } catch (Exception e) {
                log.debug("Reminder check skipped: {}", e.getMessage());
            }
        }, "dashboard-reminder-hint").start();
    }

    /**
     * Head office (main-branch admin): a "Viewing" picker that switches every
     * report / list to one branch or to all branches combined, plus the
     * Branches screen. Selling and stock changes always stay on the own branch.
     */
    // ── Role filter ────────────────────────────────────────────────────────────

    /** Which permission lets a user open each screen (the server checks every call again). */
    static boolean mayOpen(String fxml) {
        if (fxml == null) return true;
        return switch (fxml) {
            case "billing.fxml"             -> SessionManager.canSee(P.BILLING_CREATE);
            case "inventory.fxml"           -> SessionManager.canSee(P.INVENTORY_VIEW);
            case "bill_lookup.fxml"         -> SessionManager.canSee(P.BILLING_VIEW);
            case "purchase.fxml"            -> SessionManager.canSee(P.PURCHASE_RECEIVE);
            case "udhar.fxml"               -> SessionManager.canSee(P.UDHAR_MANAGE);
            case "supplier_return_sup.fxml" -> SessionManager.canSee(P.RETURNS_SUPPLIER);
            case "supplier.fxml", "company.fxml" -> SessionManager.canSee(P.MASTER_SUPPLIERS);
            case "salesman.fxml"            -> SessionManager.canSee(P.USERS_MANAGE);
            case "reports.fxml"             -> SessionManager.canSee(P.REPORTS_VIEW);
            case "cashflow.fxml"            -> SessionManager.canSee(P.FINANCE_CASHFLOW);
            case "purchase_analytics.fxml"  -> SessionManager.canSee(P.REPORTS_PURCHASE);
            case "smart_order.fxml"         -> SessionManager.canSee(P.ORDERS_SMART)
                                               || SessionManager.canSee(P.ORDERS_REQUEST)
                                               || SessionManager.canSee(P.ORDERS_REGISTER);
            case "hospital_customers.fxml", "hospital_billing.fxml", "hospital_invoices.fxml", "quotation.fxml"
                                            -> SessionManager.canSee(P.HOSPITAL_MANAGE);
            case "counter_closing.fxml"     -> SessionManager.canSee(P.COUNTER_CLOSE);
            case "transfers.fxml"           -> SessionManager.canSee(P.TRANSFERS_MANAGE);
            case "controlled_register.fxml" -> SessionManager.canSee(P.CONTROLLED_DISPENSE);
            case "audit_log.fxml"           -> SessionManager.canSee(P.AUDIT_VIEW);
            case "branches.fxml"            -> SessionManager.can(P.BRANCHES_MANAGE);
            case "settings.fxml"            -> SessionManager.canSee(P.ACCOUNT_SELF);
            default -> true;
        };
    }

    private static final class P { // short alias for the permission names above
        static final com.medstore.model.Permission
            BILLING_CREATE = com.medstore.model.Permission.BILLING_CREATE,
            BILLING_VIEW = com.medstore.model.Permission.BILLING_VIEW,
            INVENTORY_VIEW = com.medstore.model.Permission.INVENTORY_VIEW,
            PURCHASE_RECEIVE = com.medstore.model.Permission.PURCHASE_RECEIVE,
            UDHAR_MANAGE = com.medstore.model.Permission.UDHAR_MANAGE,
            RETURNS_SUPPLIER = com.medstore.model.Permission.RETURNS_SUPPLIER,
            MASTER_SUPPLIERS = com.medstore.model.Permission.MASTER_SUPPLIERS,
            USERS_MANAGE = com.medstore.model.Permission.USERS_MANAGE,
            REPORTS_VIEW = com.medstore.model.Permission.REPORTS_VIEW,
            FINANCE_CASHFLOW = com.medstore.model.Permission.FINANCE_CASHFLOW,
            REPORTS_PURCHASE = com.medstore.model.Permission.REPORTS_PURCHASE,
            ORDERS_SMART = com.medstore.model.Permission.ORDERS_SMART,
            ORDERS_REQUEST = com.medstore.model.Permission.ORDERS_REQUEST,
            ORDERS_REGISTER = com.medstore.model.Permission.ORDERS_REGISTER,
            HOSPITAL_MANAGE = com.medstore.model.Permission.HOSPITAL_MANAGE,
            COUNTER_CLOSE = com.medstore.model.Permission.COUNTER_CLOSE,
            TRANSFERS_MANAGE = com.medstore.model.Permission.TRANSFERS_MANAGE,
            CONTROLLED_DISPENSE = com.medstore.model.Permission.CONTROLLED_DISPENSE,
            AUDIT_VIEW = com.medstore.model.Permission.AUDIT_VIEW,
            BRANCHES_MANAGE = com.medstore.model.Permission.BRANCHES_MANAGE,
            ACCOUNT_SELF = com.medstore.model.Permission.ACCOUNT_SELF;
    }

    /** Hides every button, tile and card the role may not use, then any empty sidebar group. */
    private void applyRole() {
        hideDenied(shellRoot);
        show(monthCard,  SessionManager.canSee(P.REPORTS_VIEW));
        show(cashCard,   SessionManager.canSee(P.FINANCE_CASHFLOW));
        show(hospitalCard, SessionManager.canSee(P.HOSPITAL_MANAGE));
        show(udharCard,    SessionManager.canSee(P.UDHAR_MANAGE));
        boolean stock = SessionManager.canSee(P.INVENTORY_VIEW);
        show(lowStockCard, stock);
        show(expiryCard,   stock);
        boolean sales = SessionManager.canSee(P.BILLING_VIEW);
        show(todayCard, sales);
        show(billsCard, sales);
        boolean reports = SessionManager.canSee(P.REPORTS_VIEW);
        show(trendPanel, reports);
        show(topPanel,   reports);
        boolean allCounters = SessionManager.access(P.COUNTER_CLOSE) == com.medstore.model.Permission.Access.FULL;
        show(counterHeader, allCounters);
        show(counterPanel,  allCounters);
        if (!reports && !allCounters) show(topPanel.getParent(), false);

        // A group header / divider stays only if a visible button follows it before the next header.
        var kids = sidebarNav.getChildren();
        javafx.scene.Node header = null, divider = null;
        boolean any = false;
        for (javafx.scene.Node n : kids) {
            if (n instanceof Separator) {
                if (header != null) { show(header, any); if (divider != null) show(divider, any); }
                divider = n; header = null; any = false;
            } else if (n instanceof Label l && l.getStyleClass().contains("sidebar-section")) {
                header = n;
            } else if (n instanceof Button b && b.isManaged() && b != homeButton) {
                any = true;
            }
        }
        if (header != null) { show(header, any); if (divider != null) show(divider, any); }
    }

    private void hideDenied(javafx.scene.Node n) {
        if (n instanceof Button b && b.getUserData() instanceof String fxml && fxml.endsWith(".fxml")) {
            boolean ok = mayOpen(fxml);
            if (b == branchesBtn) show(b, ok); else if (!ok) show(b, false);
        }
        if (n instanceof javafx.scene.Parent p) p.getChildrenUnmodifiable().forEach(this::hideDenied);
        if (n instanceof ScrollPane sp && sp.getContent() != null) hideDenied(sp.getContent());
    }

    private static void show(javafx.scene.Node n, boolean on) {
        if (n == null) return;
        n.setVisible(on);
        n.setManaged(on);
        if (on) n.getProperties().remove(com.medstore.util.Shell.ROLE_HIDDEN);
        else n.getProperties().put(com.medstore.util.Shell.ROLE_HIDDEN, Boolean.TRUE);
    }

    private void setupHeadOfficeControls() {
        if (!SessionManager.canViewAllBranches()) return;

        String own = AppConfig.getActiveBranchCode();
        com.medstore.model.Branch all = new com.medstore.model.Branch(
                com.medstore.rpc.RpcProtocol.ALL_BRANCHES, "All branches (combined)", false);
        var items = FXCollections.<com.medstore.model.Branch>observableArrayList(all);
        items.addAll(SessionManager.getBranches());
        viewBranchCombo.setItems(items);

        String current = SessionManager.getViewBranch() == null ? own : SessionManager.getViewBranch();
        items.stream().filter(b -> b.getCode().equalsIgnoreCase(current)).findFirst()
             .ifPresent(viewBranchCombo::setValue);

        viewBranchCombo.valueProperty().addListener((obs, old, sel) -> {
            if (sel == null) return;
            boolean isOwn = sel.getCode().equalsIgnoreCase(own);
            SessionManager.setViewBranch(isOwn ? null : sel.getCode());
            branchLabel.setText(isOwn ? SessionManager.branchLabel(own)
                                      : "Viewing: " + sel.getName() + "  (billing stays on " + own + ")");
            refreshDashboard();
        });
        viewBranchCombo.setVisible(true);
        viewBranchCombo.setManaged(true);
        // the picker already names the branch: drop the badge so the top bar fits on 1366-wide screens
        branchLabel.setVisible(false);
        branchLabel.setManaged(false);
        viewBranchCombo.setTooltip(new Tooltip("Which branch the dashboard and reports show.\nBilling and stock changes always stay on " + own + "."));
    }

    /**
     * F1–F3 jump to a screen from anywhere (no screen uses them). F5–F8 only act on the dashboard
     * itself: Billing uses those keys for its own shortcuts.
     */
    private void setupKeyboardShortcuts(Scene scene) {
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.getCode() == KeyCode.F1) { openBilling();    e.consume(); }
            else if (e.getCode() == KeyCode.F2) { openInventory();  e.consume(); }
            else if (e.getCode() == KeyCode.F3) { openReports();    e.consume(); }
            else if (!shell.isHome()) { /* leave the key to the open screen */ }
            else if (e.getCode() == KeyCode.F5) { refreshDashboard(); e.consume(); }
            else if (e.getCode() == KeyCode.F6) { openCashFlow();   e.consume(); }
            else if (e.getCode() == KeyCode.F7) { openSalesmen();   e.consume(); }
            else if (e.getCode() == KeyCode.F8) { openSettings();   e.consume(); }
        });
    }

    @FXML
    public void refreshDashboard() {
        dateLabel.setText(java.time.LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy"))
                + "  ·  " + SessionManager.branchLabel(AppConfig.getActiveBranchCode()));
        boolean reports = SessionManager.canSee(P.REPORTS_VIEW);
        boolean allCounters = SessionManager.access(P.COUNTER_CLOSE) == com.medstore.model.Permission.Access.FULL;
        new Thread(() -> {
            String cur = AppConfig.get("currency_symbol", "Rs.");
            try {
                Map<String, BigDecimal> s = reportsDAO.getDashboardSummary();
                Platform.runLater(() -> {
                    BigDecimal today = n(s.get("todaySales")), bills = n(s.get("todayBillCount"));
                    todaySalesLabel.setText(cur + " " + whole(today));
                    setDelta(todayDeltaLabel, today, n(s.get("yesterdaySales")), "vs yesterday");
                    todayBillsLabel.setText(String.valueOf(bills.intValue()));
                    setDelta(billsDeltaLabel, bills, n(s.get("yesterdayBillCount")), "vs yesterday");
                    monthSalesLabel.setText(cur + " " + whole(n(s.get("monthSales"))));
                    setDelta(monthDeltaLabel, n(s.get("monthSales")), n(s.get("lastMonthToDate")), "vs same days last month");
                    cashBalanceLabel.setText(cur + " " + whole(n(s.get("cashBalance"))));

                    int low = n(s.get("lowStockCount")).intValue();
                    int soon = n(s.get("expiringSoonCount")).intValue();
                    int expired = n(s.get("expiredCount")).intValue();
                    lowStockLabel.setText(String.valueOf(low));
                    expiringSoonLabel.setText(String.valueOf(soon));
                    expirySoonCardLabel.setText(String.valueOf(soon));
                    expiredHintLabel.setText(expired > 0 ? expired + " already expired in stock · open list" : "Open list");
                    udharCountLabel.setText(String.valueOf(n(s.get("udharCustomers")).intValue()));
                    udharAmountLabel.setText(cur + " " + whole(n(s.get("udharDue"))) + " in total · open ledger");
                    updatedLabel.setText("Updated " + java.time.LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm")));
                });
            } catch (Exception e) {
                log.error("Dashboard refresh failed", e);
            }
            if (SessionManager.canSee(P.HOSPITAL_MANAGE)) {
                try {
                    com.medstore.model.HospitalDuesSummary h = new com.medstore.dao.HospitalReportsDAO().duesSummary();
                    Platform.runLater(() -> {
                        hospitalDuesLabel.setText(cur + " " + whole(h.getTotalDues()));
                        hospitalDetailLabel.setText("Over 90 days " + cur + " " + whole(h.getOver90())
                            + " · " + h.getChequesToClear() + " cheque(s) to clear"
                            + (h.getChequesDueToday() > 0 ? " · " + h.getChequesDueToday() + " to deposit" : ""));
                    });
                } catch (Exception e) {
                    log.error("Hospital dues card failed", e);
                }
            }
            if (reports) loadTrendAndTop(cur);
            if (allCounters) loadCounterActivity(cur);
        }, "dashboard-refresh").start();
    }

    /** Weekly line chart and today's top sellers (reports.view only). Runs on the refresh thread. */
    private void loadTrendAndTop(String cur) {
        try {
            java.time.LocalDate today = java.time.LocalDate.now();
            java.time.LocalDate from = today.minusDays(6);
            var rows = reportsDAO.getSalesSummaryByDay(from.atStartOfDay(), today.plusDays(1).atStartOfDay().minusSeconds(1));
            Map<java.time.LocalDate, BigDecimal> byDay = new java.util.HashMap<>();
            for (Map<String, Object> r : rows) {
                Object d = r.get("sale_date");
                if (d == null) continue;
                String ds = String.valueOf(d);
                byDay.put(java.time.LocalDate.parse(ds.length() >= 10 ? ds.substring(0, 10) : ds), num(r.get("total_sales")));
            }
            var top = reportsDAO.getTopSellingMedicines(today.atStartOfDay(), java.time.LocalDateTime.now(), 5);
            Platform.runLater(() -> {
                showChart(from, byDay, cur);
                showTopSelling(top, cur);
            });
        } catch (Exception e) {
            log.warn("Sales trend failed: {}", e.getMessage());
        }
    }

    private void showChart(java.time.LocalDate from, Map<java.time.LocalDate, BigDecimal> byDay, String cur) {
        javafx.scene.chart.CategoryAxis x = new javafx.scene.chart.CategoryAxis();
        javafx.scene.chart.NumberAxis y = new javafx.scene.chart.NumberAxis();
        y.setForceZeroInRange(true);
        y.setTickLabelFormatter(new javafx.util.StringConverter<>() {
            @Override public String toString(Number v) {
                double d = v.doubleValue();
                return d >= 1_000_000 ? String.format("%.1fM", d / 1_000_000) : d >= 10_000 ? String.format("%.0fk", d / 1000) : String.format("%,.0f", d);
            }
            @Override public Number fromString(String s) { return 0; }
        });
        javafx.scene.chart.AreaChart<String, Number> chart = new javafx.scene.chart.AreaChart<>(x, y);
        chart.getStyleClass().add("sales-chart");
        chart.setLegendVisible(false);
        chart.setAnimated(false);
        chart.setCreateSymbols(true);
        chart.setVerticalGridLinesVisible(false);
        chart.setAlternativeRowFillVisible(false);
        javafx.scene.chart.XYChart.Series<String, Number> series = new javafx.scene.chart.XYChart.Series<>();
        DateTimeFormatter dayFmt = DateTimeFormatter.ofPattern("EEE d");
        BigDecimal week = BigDecimal.ZERO;
        for (int i = 0; i < 7; i++) {
            java.time.LocalDate d = from.plusDays(i);
            BigDecimal v = byDay.getOrDefault(d, BigDecimal.ZERO);
            week = week.add(v);
            series.getData().add(new javafx.scene.chart.XYChart.Data<>(i == 6 ? "Today" : d.format(dayFmt), v));
        }
        chart.getData().add(series);
        for (var dpt : series.getData()) {
            if (dpt.getNode() != null) {
                Tooltip.install(dpt.getNode(), new Tooltip(dpt.getXValue() + ": " + cur + " " + whole(new BigDecimal(dpt.getYValue().toString()))));
            }
        }
        weekTotalLabel.setText(cur + " " + whole(week) + " this week  ·  average " + cur + " "
                + whole(week.divide(BigDecimal.valueOf(7), 0, java.math.RoundingMode.HALF_UP)) + " a day");
        chartHolder.getChildren().setAll(chart);
    }

    private void showTopSelling(java.util.List<Map<String, Object>> top, String cur) {
        topSellingBox.getChildren().clear();
        if (top.isEmpty()) {
            topSellingBox.getChildren().add(emptyLine("No sales yet today."));
            return;
        }
        int rank = 1;
        for (Map<String, Object> r : top) {
            Label no = new Label(String.valueOf(rank++)); no.getStyleClass().add("list-rank");
            Label name = new Label(String.valueOf(r.get("medicine_name"))); name.getStyleClass().add("list-main");
            name.setMaxWidth(Double.MAX_VALUE); name.setMinWidth(0);
            Label qty = new Label(num(r.get("total_qty")).stripTrailingZeros().toPlainString() + " sold");
            qty.getStyleClass().add("list-sub");
            Label amt = new Label(cur + " " + whole(num(r.get("total_revenue")))); amt.getStyleClass().add("list-num");
            amt.setMinWidth(Region.USE_PREF_SIZE);
            VBox mid = new VBox(0, name, qty);
            HBox.setHgrow(mid, Priority.ALWAYS); mid.setMinWidth(0);
            HBox row = new HBox(10, no, mid, amt);
            row.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
            row.getStyleClass().add("list-row");
            topSellingBox.getChildren().add(row);
        }
    }

    /** Last 5 counter closings with a "View all" link (the full table is on Counter Closing). */
    private void loadCounterActivity(String cur) {
        try {
            var list = counterDAO.getAllRecentClosings(5);
            Platform.runLater(() -> {
                counterBox.getChildren().clear();
                if (list.isEmpty()) { counterBox.getChildren().add(emptyLine("No counter closings recorded yet.")); return; }
                for (CounterClosing c : list) {
                    String who = c.getUserFullName() != null ? c.getUserFullName() : "";
                    Label title = new Label("Counter " + c.getCounterNumber() + " · "
                            + ("NIGHT".equals(c.getShiftType()) ? "Night" : "Morning") + (who.isEmpty() ? "" : " · " + who));
                    title.getStyleClass().add("list-main"); title.setMinWidth(0);
                    Label when = new Label((c.getClosedAt() != null ? c.getClosedAt().format(DT_FMT)
                            : c.getClosingDate() != null ? c.getClosingDate().format(DATE_FMT) : "")
                            + " · " + c.getTotalBills() + " bills");
                    when.getStyleClass().add("list-sub");
                    BigDecimal diff = c.getCashDifference();
                    Label amt = new Label(cur + " " + whole(c.getTotalSales()));
                    amt.getStyleClass().add("list-num"); amt.setMinWidth(Region.USE_PREF_SIZE);
                    Label d = new Label(diff == null || diff.signum() == 0 ? "cash matched"
                            : (diff.signum() > 0 ? "+" : "−") + cur + " " + whole(diff.abs()) + (diff.signum() > 0 ? " over" : " short"));
                    d.getStyleClass().add(diff == null || diff.signum() == 0 ? "text-ok" : diff.signum() > 0 ? "text-warn" : "text-danger");
                    Styles.set(d, "fs-12"); d.setMinWidth(Region.USE_PREF_SIZE);
                    VBox left = new VBox(0, title, when); HBox.setHgrow(left, Priority.ALWAYS); left.setMinWidth(0);
                    VBox right = new VBox(0, amt, d); right.setAlignment(javafx.geometry.Pos.CENTER_RIGHT);
                    HBox row = new HBox(10, left, right);
                    row.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
                    row.getStyleClass().add("list-row");
                    counterBox.getChildren().add(row);
                }
            });
        } catch (Exception e) {
            log.warn("Counter activity load failed: {}", e.getMessage());
        }
    }

    private static Label emptyLine(String text) {
        Label l = new Label(text);
        l.getStyleClass().add("muted");
        l.setPadding(new javafx.geometry.Insets(8, 0, 8, 0));
        return l;
    }

    /** "▲ 12% vs yesterday" in green, "▼ 8% …" in red; plain text when there is nothing to compare. */
    private static void setDelta(Label l, BigDecimal now, BigDecimal before, String what) {
        l.getStyleClass().removeAll("up", "down");
        l.setGraphic(null);
        if (before.signum() == 0) {
            l.setText("Nothing to compare " + what);
            return;
        }
        BigDecimal pct = now.subtract(before).multiply(BigDecimal.valueOf(100)).divide(before, 0, java.math.RoundingMode.HALF_UP);
        boolean up = pct.signum() >= 0;
        l.getStyleClass().add(up ? "up" : "down");
        l.setText((up ? "▲ +" : "▼ −") + pct.abs() + "% " + what);
    }

    private static BigDecimal n(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    private static BigDecimal num(Object o) {
        if (o == null) return BigDecimal.ZERO;
        if (o instanceof BigDecimal b) return b;
        try { return new BigDecimal(String.valueOf(o)); } catch (NumberFormatException e) { return BigDecimal.ZERO; }
    }

    private static String whole(BigDecimal v) {
        return v == null ? "0" : String.format("%,.0f", v);
    }

    // ── Alert cards open the list already filtered ─────────────────────────────

    @FXML private void openLowStock() { openInventoryChip("#chipLow"); }
    @FXML private void openExpiring() { openInventoryChip("#chipExpiring"); }

    private void openInventoryChip(String chipId) {
        if (!mayOpen("inventory.fxml")) return;
        javafx.scene.Parent root = shell.open("inventory.fxml", "Inventory");
        if (root != null && root.lookup(chipId) instanceof ToggleButton chip) chip.setSelected(true);
    }

    // ── Sidebar navigation ─────────────────────────────────────────────────────

    @FXML private void openBilling()    { openWindow("billing.fxml",     "POS Billing",     true); }
    @FXML private void openInventory()  { openWindow("inventory.fxml",   "Inventory",       true); }
    @FXML private void openSalesmen()   { openWindow("salesman.fxml",    "Salesmen",        true); }
    @FXML private void openReports()    { openWindow("reports.fxml",     "Reports",         true); }
    @FXML private void openCashFlow()   { openWindow("cashflow.fxml",    "Cash Flow",       true); }
    @FXML private void openSettings()   { openWindow("settings.fxml",    "Settings",        false); }
    @FXML private void openBranches()   { openWindow("branches.fxml",    "Branches",        false); }
    @FXML private void openTransfers()          { openWindow("transfers.fxml",           "Stock Transfers",           false); }
    @FXML private void openControlledRegister() { openWindow("controlled_register.fxml", "Controlled Drug Register",  true);  }
    @FXML private void openAuditLog()           { openWindow("audit_log.fxml",           "Audit Log",                 true);  }
    @FXML private void openBillLookup() { openWindow("bill_lookup.fxml", "Bill Lookup",     true); }
    // ── New modules ────────────────────────────────────────────────────────────
    @FXML private void openSuppliers()       { openWindow("supplier.fxml",            "Suppliers",         true); }
    @FXML private void openCompanies()       { openWindow("company.fxml",             "Companies",         true); }
    @FXML private void openPurchase()        { openWindow("purchase.fxml",             "Purchase Invoice",  true); }
    @FXML private void openSupplierReturn()  { openWindow("supplier_return_sup.fxml",  "Supplier Return",   true); }
    @FXML private void openCounterClosing()      { openWindow("counter_closing.fxml",        "Counter Closing",     false); }
    @FXML private void openPurchaseAnalytics()   { openWindow("purchase_analytics.fxml",    "Purchase Analytics",  true);  }
    @FXML private void openUdhar()               { openWindow("udhar.fxml",                 "Udhar (Credit)",      true);  }
    @FXML private void openSmartOrders()          { openWindow("smart_order.fxml",            "Smart Purchase Orders",    true); }
    @FXML private void openHospitalCustomers()   { openWindow("hospital_customers.fxml",     "Hospital Customers",       true); }
    @FXML private void openHospitalBilling()     { openWindow("hospital_billing.fxml",       "Hospital Supply Invoice",  true); }
    @FXML private void openHospitalInvoices()    { openWindow("hospital_invoices.fxml",      "Invoices & Payments",      true); }
    @FXML private void openQuotation()           { openWindow("quotation.fxml",              "Quotation",                true); }

    @FXML
    private void handleLogout() {
        if (AlertUtil.confirm("Logout", "Are you sure you want to log out?")) {
            SessionManager.logout();
            // Close every open screen (billing, reports …) so nothing keeps using the old session
            for (javafx.stage.Window w : new java.util.ArrayList<>(javafx.stage.Window.getWindows())) {
                if (w instanceof Stage s) s.close();
            }
            com.medstore.MainApp.showLogin(new Stage());
        }
    }

    @FXML private void showDashboard() { shell.showHome(); }
    @FXML private void openPalette()   { com.medstore.util.CommandPalette.show(shell, shellRoot.getScene().getWindow()); }

    /** Opens a screen inside the main window (the maximized flag is from the old one-window-per-screen design). */
    private void openWindow(String fxml, String title, boolean maximized) {
        if (!mayOpen(fxml)) return;   // shortcut keys / palette for a screen the role lacks
        shell.open(fxml, title);
    }

    private String fmt(BigDecimal v) {
        return v == null ? "0.00" : String.format("%,.2f", v);
    }
}
