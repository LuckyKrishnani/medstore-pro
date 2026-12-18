package com.medstore.util;

import javafx.collections.ListChangeListener;
import javafx.geometry.Rectangle2D;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.stage.WindowEvent;

/**
 * Every window and dialog opens no larger than 90% of the visible screen (taskbar
 * excluded) and fully on it, so buttons at the bottom stay reachable on a 1366 × 768
 * PC at 115–130% scale. Installed once at start-up.
 */
public final class WindowFit {

    private static final double MAX_SHARE = 0.90;
    private static final String KEY = "medstore.windowFit";

    private WindowFit() {}

    public static void installGlobal() {
        Window.getWindows().addListener((ListChangeListener<Window>) c -> {
            while (c.next()) for (Window w : c.getAddedSubList()) hook(w);
        });
        for (Window w : Window.getWindows()) hook(w);
    }

    private static void hook(Window w) {
        if (w.getProperties().putIfAbsent(KEY, Boolean.TRUE) != null) return;
        w.addEventHandler(WindowEvent.WINDOW_SHOWN, e -> fit(w));
    }

    /** Shrinks and moves {@code w} so it fits min(its size, 90% of the screen it is on). */
    public static void fit(Window w) {
        if (w instanceof Stage s && (s.isMaximized() || s.isFullScreen())) return;
        Rectangle2D vb = screenOf(w).getVisualBounds();
        double maxW = Math.floor(vb.getWidth() * MAX_SHARE), maxH = Math.floor(vb.getHeight() * MAX_SHARE);
        boolean resized = false;
        if (w.getWidth() > maxW)  { w.setWidth(maxW);  resized = true; }
        if (w.getHeight() > maxH) { w.setHeight(maxH); resized = true; }
        boolean outside = w.getX() < vb.getMinX() || w.getY() < vb.getMinY()
                || w.getX() + w.getWidth() > vb.getMaxX() || w.getY() + w.getHeight() > vb.getMaxY();
        if (resized || outside) {
            w.setX(vb.getMinX() + (vb.getWidth() - w.getWidth()) / 2);
            w.setY(vb.getMinY() + (vb.getHeight() - w.getHeight()) / 2);
        }
    }

    private static Screen screenOf(Window w) {
        var hits = Screen.getScreensForRectangle(w.getX(), w.getY(), Math.max(1, w.getWidth()), Math.max(1, w.getHeight()));
        return hits.isEmpty() ? Screen.getPrimary() : hits.get(0);
    }
}
