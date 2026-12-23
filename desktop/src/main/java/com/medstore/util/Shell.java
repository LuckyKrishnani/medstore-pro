package com.medstore.util;

import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableValue;
import javafx.css.PseudoClass;
import javafx.event.EventHandler;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.Label;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;
import org.kordamp.ikonli.javafx.FontIcon;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The app shell: one main window with a sidebar and top bar; screens open in its centre
 * instead of in separate windows.
 *
 * <ul>
 *   <li>Sidebar buttons whose {@code userData} is an FXML name are the navigation items; the one for
 *       the open screen is marked {@code :selected}.</li>
 *   <li>Screens with work in progress (billing, purchase, hospital invoice) stay alive when you switch
 *       away, so a half-made bill is not lost. Every other screen is loaded fresh each time it is
 *       opened, so its figures are never stale.</li>
 *   <li>Ctrl+K opens the {@link CommandPalette} (find a screen or a medicine).</li>
 * </ul>
 *
 * Screens should not assume they own a window: use {@link #closeScreen} for "Close" buttons and
 * {@link #onKeys} for keyboard shortcuts (they then only fire while that screen is shown).
 */
public final class Shell {

    private static final Logger log = LoggerFactory.getLogger(Shell.class);

    private static final String KEY    = "medstore.shell";
    private static final String SCREEN = "medstore.shell.screen";
    private static final PseudoClass SELECTED = PseudoClass.getPseudoClass("selected");
    private static final Set<String> KEEP_ALIVE = Set.of("billing.fxml", "purchase.fxml", "hospital_billing.fxml", "bill_lookup.fxml");

    /** A place the user can go to: shown in the sidebar and in the command palette. */
    public record Destination(String fxml, String title, String iconLiteral, String section) {}

    private final BorderPane frame;
    private final Node home;
    private final String homeTitle;
    private final Label titleLabel;
    private final Map<String, ButtonBase> navButtons = new HashMap<>();
    private final List<Destination> destinations = new ArrayList<>();
    private final Map<String, Parent> alive = new HashMap<>();
    private ButtonBase homeButton;
    private Runnable onHome;
    private String current;          // FXML of the open screen; null = home
    private String currentTitle;
    /** Screens to go back to (most recent first); emptied when the dashboard is shown. */
    private final java.util.Deque<Destination> history = new java.util.ArrayDeque<>();
    private javafx.scene.control.Button backButton;
    private boolean adminHome;

    // Compact sidebar (icons only) gives screens room on 1366-wide shop PCs. Automatic: compact while
    // a screen is open and the window is narrower than COMPACT_BELOW; the ☰ button overrides that.
    private static final PseudoClass COMPACT = PseudoClass.getPseudoClass("compact");
    /** Node property set on sidebar items hidden for the user's role: the compact toggle must not re-show them. */
    public static final String ROLE_HIDDEN = "shell.roleHidden";
    private static final double COMPACT_BELOW = 1600;
    private Parent sidebar;
    private Boolean userCompact;     // null = automatic
    private boolean compact;

    public Shell(BorderPane frame, Label titleLabel, String homeTitle) {
        this.frame = frame;
        this.home = frame.getCenter();
        this.titleLabel = titleLabel;
        this.homeTitle = homeTitle;
        frame.getProperties().put(KEY, this);
        whenInScene(frame, this::installGlobalKeys);
        setTitle(homeTitle);
    }

    // ── set-up ────────────────────────────────────────────────────────────────

    /** Registers every button under {@code sidebar} whose userData names an FXML file. */
    public void registerNav(Parent sidebar) {
        if (this.sidebar == null) setupSidebar(sidebar);
        String[] section = {""};
        walk(sidebar, n -> {
            if (n instanceof Label l && l.getStyleClass().contains("sidebar-section")) {
                section[0] = l.getText();
            } else if (n instanceof ButtonBase b && b.getUserData() instanceof String fxml && fxml.endsWith(".fxml")) {
                navButtons.put(fxml, b);
                String icon = b.getGraphic() instanceof FontIcon fi && fi.getIconCode() != null
                        ? fi.getIconCode().getDescription() : "mdi2a-application-outline";
                // invisible buttons (e.g. Branches for non-head-office users) are added once shown
                if (b.getProperties().putIfAbsent(KEY, Boolean.TRUE) == null) {
                    b.visibleProperty().addListener((o, was, now) -> refreshDestinations(sidebar));
                }
                if (b.isVisible()) destinations.add(new Destination(fxml, b.getText(), icon, section[0]));
            }
        });
    }

    private void refreshDestinations(Parent sidebar) {
        destinations.clear();
        navButtons.clear();
        registerNav(sidebar);
    }

    public void setHomeButton(ButtonBase b) { this.homeButton = b; select(b); }
    public void setOnHome(Runnable r)        { this.onHome = r; }
    /** The admin dashboard has more F-keys than the salesman one; the Ctrl+/ sheet lists the right set. */
    public void setAdminHome(boolean admin)  { this.adminHome = admin; }

    public List<Destination> destinations() {
        List<Destination> all = new ArrayList<>();
        all.add(new Destination(null, homeTitle, "mdi2v-view-dashboard-outline", ""));
        all.addAll(destinations);
        return all;
    }

    public boolean isHome() { return current == null; }

    // ── navigation ────────────────────────────────────────────────────────────

    public void showHome() {
        frame.setCenter(home);
        current = null;
        currentTitle = null;
        history.clear();
        updateBack();
        select(homeButton);
        setTitle(homeTitle);
        applyCompact();
        if (onHome != null) onHome.run();
    }

    /** Back to the screen before this one (the dashboard when there is none). */
    public void back() {
        Destination prev = history.poll();
        if (prev == null) { showHome(); return; }
        if (open(prev.fxml(), prev.title(), true) == null) showHome();
    }

    /** Back from the screen holding {@code anyNodeInScreen}; closes its window when it is not in the shell. */
    public static void goBack(Node anyNodeInScreen) {
        Shell shell = of(anyNodeInScreen);
        if (shell != null) shell.back();
        else if (anyNodeInScreen.getScene() != null && anyNodeInScreen.getScene().getWindow() instanceof Stage s) s.close();
    }

    /** The "← Back" button on the top bar, shown while there is a screen to go back to. */
    private void updateBack() {
        if (backButton == null) {
            if (titleLabel == null || !(titleLabel.getParent() instanceof javafx.scene.layout.Pane bar)) return;
            backButton = new javafx.scene.control.Button();
            backButton.setGraphic(new FontIcon("mdi2a-arrow-left"));
            backButton.getStyleClass().addAll("btn-secondary");
            backButton.setFocusTraversable(false);
            backButton.setOnAction(e -> back());
            int at = bar.getChildren().indexOf(titleLabel);
            bar.getChildren().add(Math.max(at, 0), backButton);
        }
        Destination prev = history.peek();
        boolean show = current != null;
        backButton.setVisible(show);
        backButton.setManaged(show);
        String to = prev != null ? prev.title() : homeTitle;
        backButton.setText("Back to " + to);
        backButton.setTooltip(new javafx.scene.control.Tooltip("Back to " + to + "  (Alt+←)"));
    }

    public void go(Destination d) {
        if (d.fxml() == null) showHome(); else open(d.fxml(), d.title());
    }

    /** Opens a screen in the main area. Returns its root (or null if it could not be loaded). */
    public Parent open(String fxml, String title) { return open(fxml, title, false); }

    /**
     * Opens a new copy of a screen even when that screen is the one showing (e.g. the next scanned bill
     * after one is saved). The screen being replaced is not added to Back.
     */
    public Parent openFresh(String fxml, String title) {
        alive.remove(fxml);
        if (fxml.equals(current)) current = null;   // replaced, not stacked: Back still goes where it went before
        return open(fxml, title, false);
    }

    /** Opens a screen in place of the one showing, which is not added to Back. */
    public Parent openInstead(String fxml, String title) {
        String was = current;
        if (fxml.equals(was)) return open(fxml, title);
        current = null;
        Parent p = open(fxml, title, false);
        if (p == null) current = was;
        return p;
    }

    private Parent open(String fxml, String title, boolean fromBack) {
        if (fxml.equals(current)) return (Parent) frame.getCenter();
        try {
            Parent root = alive.get(fxml);
            if (root == null) {
                root = FxmlLoader.loadRoot(fxml);
                root.getProperties().put(SCREEN, fxml);   // before it joins the scene: see onKeys
                if (KEEP_ALIVE.contains(fxml)) alive.put(fxml, root);
            }
            if (current != null && !fromBack) {
                history.remove(new Destination(current, currentTitle, null, null));
                history.push(new Destination(current, currentTitle, null, null));
                while (history.size() > 20) history.removeLast();
            }
            history.removeIf(d -> d.fxml().equals(fxml));
            frame.setCenter(root);
            current = fxml;
            currentTitle = title;
            select(navButtons.get(fxml));
            setTitle(title);
            updateBack();
            applyCompact();
            return root;
        } catch (Exception e) {
            Throwable cause = e;
            while (cause.getCause() != null) cause = cause.getCause();
            log.error("Failed to open screen: {}", fxml, e);
            AlertUtil.error("Navigation Error", "Could not open " + title + ":\n"
                    + cause.getClass().getSimpleName() + ": " + cause.getMessage());
            return null;
        }
    }

    /** Dev mode Ctrl+R: throw the open screen away and load it again from disk. */
    private void reloadCurrent() {
        if (current == null) return;
        String fxml = current;
        String title = titleLabel != null ? titleLabel.getText() : fxml;
        alive.remove(fxml);
        current = null;
        open(fxml, title);
    }

    private void setupSidebar(Parent sb) {
        this.sidebar = sb;
        if (titleLabel != null && titleLabel.getParent() instanceof javafx.scene.layout.Pane bar) {
            javafx.scene.control.Button toggle = new javafx.scene.control.Button();
            toggle.setGraphic(new FontIcon("mdi2m-menu"));
            toggle.getStyleClass().add("topbar-icon-btn");
            toggle.setTooltip(new javafx.scene.control.Tooltip("Show or hide the menu names"));
            toggle.setOnAction(e -> { userCompact = !compact; applyCompact(); });
            bar.getChildren().add(0, toggle);
        }
        walk(sb, n -> {
            if (n instanceof ButtonBase b && b.getStyleClass().contains("sidebar-btn") && b.getText() != null) {
                b.setTooltip(new javafx.scene.control.Tooltip(b.getText()));
            }
        });
        frame.widthProperty().addListener((o, was, now) -> applyCompact());
    }

    private void applyCompact() {
        if (sidebar == null) return;
        boolean want = userCompact != null ? userCompact
                : current != null && frame.getWidth() > 0 && frame.getWidth() < COMPACT_BELOW;
        if (want == compact) return;
        compact = want;
        Node outer = frame.getLeft();
        if (outer instanceof javafx.scene.layout.Region r) r.setPrefWidth(javafx.scene.layout.Region.USE_COMPUTED_SIZE);
        if (outer != null) outer.pseudoClassStateChanged(COMPACT, compact);
        sidebar.pseudoClassStateChanged(COMPACT, compact);
        walk(sidebar, n -> {
            boolean textOnly = n instanceof Label l && (l.getStyleClass().contains("sidebar-section") || "versionLabel".equals(l.getId()))
                    || n instanceof javafx.scene.layout.VBox v && v.getParent() != null && v.getParent().getStyleClass().contains("sidebar-brand");
            if (textOnly && !n.getProperties().containsKey(ROLE_HIDDEN)) { n.setVisible(!compact); n.setManaged(!compact); }
        });
        UiEnhancer.refresh(sidebar);
    }

    private void select(ButtonBase b) {
        navButtons.values().forEach(x -> x.pseudoClassStateChanged(SELECTED, false));
        if (homeButton != null) homeButton.pseudoClassStateChanged(SELECTED, false);
        if (b != null) b.pseudoClassStateChanged(SELECTED, true);
    }

    private void setTitle(String title) {
        if (titleLabel != null) titleLabel.setText(title);
        if (frame.getScene() != null && frame.getScene().getWindow() instanceof Stage s) {
            s.setTitle("Darshan Medical Store — " + title);
        }
    }

    private void installGlobalKeys(Scene scene) {
        scene.addEventFilter(KeyEvent.KEY_PRESSED, e -> {
            if (e.isShortcutDown() && e.getCode() == KeyCode.K) {
                CommandPalette.show(this, scene.getWindow());
                e.consume();
            } else if (e.isShortcutDown() && e.getCode() == KeyCode.R && HotReloadService.isDevMode()) {
                reloadCurrent();
                e.consume();
            } else if (e.isAltDown() && e.getCode() == KeyCode.LEFT && current != null) {
                back();
                e.consume();
            } else if (e.isShortcutDown() && (e.getCode() == KeyCode.SLASH || e.getCode() == KeyCode.DIVIDE)) {
                KeyboardHelp.show(scene.getWindow(), current, adminHome);
                e.consume();
            }
        });
    }

    // ── helpers for screens ───────────────────────────────────────────────────

    /** The shell that hosts {@code n}, or null when {@code n} is in a window of its own. */
    public static Shell of(Node n) {
        if (n == null || n.getScene() == null) return null;
        return n.getScene().getRoot().getProperties().get(KEY) instanceof Shell s ? s : null;
    }

    /** "Close" for a screen: back to the dashboard inside the shell, otherwise closes its window. */
    public static void closeScreen(Node anyNodeInScreen) {
        Shell shell = of(anyNodeInScreen);
        if (shell != null && screenRoot(anyNodeInScreen).getProperties().containsKey(SCREEN)) {
            shell.showHome();
        } else if (anyNodeInScreen.getScene() != null && anyNodeInScreen.getScene().getWindow() instanceof Stage s) {
            s.close();
        }
    }

    /**
     * Keyboard shortcuts for one screen. They are attached to the screen's own root, so they only
     * fire while that screen is shown (and not on other screens of the shell).
     * @param filter true = see keys before the focused control does (like Scene.addEventFilter)
     */
    public static void onKeys(Node anyNodeInScreen, boolean filter, EventHandler<KeyEvent> handler) {
        whenInScene(anyNodeInScreen, scene -> {
            Node target = screenRoot(anyNodeInScreen);
            if (filter) target.addEventFilter(KeyEvent.KEY_PRESSED, handler);
            else        target.addEventHandler(KeyEvent.KEY_PRESSED, handler);
        });
    }

    private static Node screenRoot(Node n) {
        Node cur = n;
        while (cur.getParent() != null && !cur.getProperties().containsKey(SCREEN)) cur = cur.getParent();
        return cur;
    }

    /** Runs {@code action} once, the first time {@code n} is in a scene. */
    private static void whenInScene(Node n, java.util.function.Consumer<Scene> action) {
        if (n.getScene() != null) { action.accept(n.getScene()); return; }
        n.sceneProperty().addListener(new ChangeListener<>() {
            @Override public void changed(ObservableValue<? extends Scene> o, Scene old, Scene now) {
                if (now == null) return;
                n.sceneProperty().removeListener(this);
                action.accept(now);
            }
        });
    }

    private static void walk(Node n, java.util.function.Consumer<Node> f) {
        f.accept(n);
        if (n instanceof javafx.scene.control.ScrollPane sp) { if (sp.getContent() != null) walk(sp.getContent(), f); return; }
        if (n instanceof Parent p) for (Node c : p.getChildrenUnmodifiable()) walk(c, f);
    }
}
