package com.medstore.launcher;

import javax.swing.*;
import java.awt.*;

/** Small "Updating MedStore" window with a progress bar (Swing: no JavaFX needed here). */
final class ProgressWindow {

    private JFrame frame;
    private JProgressBar bar;
    private JLabel label;

    void show(String title) {
        if (GraphicsEnvironment.isHeadless()) return;
        run(() -> {
            frame = new JFrame("MedStore");
            label = new JLabel(title);
            bar = new JProgressBar(0, 1000);
            bar.setStringPainted(true);
            JPanel p = new JPanel(new BorderLayout(0, 10));
            p.setBorder(BorderFactory.createEmptyBorder(18, 20, 18, 20));
            p.add(label, BorderLayout.NORTH);
            p.add(bar, BorderLayout.CENTER);
            frame.setContentPane(p);
            frame.setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
            frame.setSize(420, 120);
            frame.setLocationRelativeTo(null);
            frame.setVisible(true);
        });
    }

    void progress(long done, long total, String text) {
        if (frame == null) return;
        run(() -> {
            bar.setValue(total <= 0 ? 0 : (int) Math.min(1000, done * 1000 / total));
            bar.setString(String.format("%.1f of %.1f MB", done / 1048576.0, total / 1048576.0));
            label.setText(text);
        });
    }

    void close() {
        if (frame == null) return;
        run(() -> frame.dispose());
        frame = null;
    }

    static void message(String title, String text) {
        if (GraphicsEnvironment.isHeadless()) return;
        JOptionPane.showMessageDialog(null, text, title, JOptionPane.WARNING_MESSAGE);
    }

    private static void run(Runnable r) {
        try { SwingUtilities.invokeAndWait(r); } catch (Exception ignored) { }
    }
}
