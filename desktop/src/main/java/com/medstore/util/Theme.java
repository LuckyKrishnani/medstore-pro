package com.medstore.util;

import atlantafx.base.theme.PrimerDark;
import atlantafx.base.theme.PrimerLight;
import javafx.application.Application;
import javafx.collections.ListChangeListener;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.stage.Window;

import java.util.prefs.Preferences;

/**
 * Look of the app: AtlantaFX Primer (light or dark) as the base for every control, the
 * app's own styles.css (design tokens + components) layered on top in every scene.
 *
 * Appearance choices are per PC (java.util.prefs, the Windows registry), not per user
 * account, so a dark counter PC stays dark whoever logs in:
 *   - theme: light / dark — switches live; the "theme-dark" class on each window's root
 *     swaps the colour tokens in styles.css.
 *   - UI scale: 100 / 115 / 130 % — applied as the Windows render scale when the app
 *     starts (crisp text, everything scales together), so it needs a restart.
 */
public final class Theme {

    private static final Preferences PREFS = Preferences.userNodeForPackage(Theme.class);
    private static final String KEY_DARK  = "ui.dark";
    private static final String KEY_SCALE = "ui.scalePercent";
    public  static final int[] SCALES = {100, 115, 130};

    private static boolean listening;

    private Theme() {}

    public static boolean isDark()     { return PREFS.getBoolean(KEY_DARK, false); }
    public static int scalePercent()   {
        int p = PREFS.getInt(KEY_SCALE, 100);
        for (int s : SCALES) if (s == p) return p;
        return 100;
    }

    /**
     * Call from main() BEFORE the JavaFX toolkit starts. Multiplies the Windows display
     * scale by the chosen UI scale. Does nothing at 100 % (Windows' own scale is used).
     */
    public static void applyScaleProperty() {
        int pct = scalePercent();
        if (pct == 100 || System.getProperty("glass.win.uiScale") != null) return;
        double os = 1.0;
        try {
            os = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment()
                    .getDefaultScreenDevice().getDefaultConfiguration()
                    .getDefaultTransform().getScaleX();
        } catch (Throwable ignored) { /* headless or no AWT: assume 100 % */ }
        double s = os * pct / 100.0;
        System.setProperty("glass.win.uiScale", String.format(java.util.Locale.ROOT, "%.2f", s));
        System.setProperty("glass.gtk.uiScale", String.format(java.util.Locale.ROOT, "%.2f", s));
    }

    /** Call once on the FX thread before the first window is shown. */
    public static void applyBase() {
        applyUserAgent(isDark());
        if (!listening) {
            listening = true;
            // every window that opens later (dialogs, popups, print previews) gets the theme class
            Window.getWindows().addListener((ListChangeListener<Window>) c -> {
                while (c.next()) for (Window w : c.getAddedSubList()) {
                    tag(w.getScene());
                    w.sceneProperty().addListener((o, a, s) -> tag(s));
                }
            });
        }
    }

    /** Switch light/dark now, for every open window, and remember it. */
    public static void setDark(boolean dark) {
        PREFS.putBoolean(KEY_DARK, dark);
        applyUserAgent(dark);
        for (Window w : Window.getWindows()) tag(w.getScene());
    }

    public static void setScalePercent(int pct) { PREFS.putInt(KEY_SCALE, pct); }

    /** Add/remove the theme class on a scene's root (and follow later root changes). */
    public static void tag(Scene scene) {
        if (scene == null) return;
        apply(scene.getRoot());
        if (scene.getProperties().putIfAbsent("ms.themeListener", Boolean.TRUE) == null)
            scene.rootProperty().addListener((o, a, r) -> apply(r));
    }

    private static void apply(Parent root) {
        if (root == null) return;
        boolean dark = isDark();
        root.getStyleClass().remove("theme-dark");
        if (dark) root.getStyleClass().add("theme-dark");
    }

    private static void applyUserAgent(boolean dark) {
        Application.setUserAgentStylesheet(dark ? new PrimerDark().getUserAgentStylesheet()
                                                : new PrimerLight().getUserAgentStylesheet());
    }
}
