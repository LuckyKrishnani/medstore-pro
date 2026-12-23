package com.medstore.util;

import com.medstore.model.OcrPage;
import org.junit.jupiter.api.Test;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The reader that comes with the app: the models load and a printed table is read, upright and on its side. */
class PaddleOcrTest {

    private static BufferedImage bill() {
        BufferedImage img = new BufferedImage(900, 420, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 900, 420);
        g.setColor(Color.BLACK);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 20));
        String[][] rows = {{"Description", "Qty", "Rate", "Gross"}, {"PANADOL TABLETS", "12", "495.55", "5,946.60"},
                {"BRUFEN SYRUP", "3", "382.50", "1,147.50"}, {"RISEK CAPSULES", "20", "552.50", "11,050.00"}};
        int[] x = {40, 420, 560, 720};
        for (int r = 0; r < rows.length; r++) for (int c = 0; c < 4; c++) g.drawString(rows[r][c], x[c], 80 + r * 70);
        g.dispose();
        return img;
    }

    private static void check(OcrPage p, int turn) {
        assertEquals(turn, p.turn);
        List<String> words = p.words.stream().map(w -> w.text).toList();
        for (String s : new String[]{"PANADOL", "495.55", "382.50", "1,147.50", "12", "20"}) assertTrue(words.contains(s), s + " in " + words);
        OcrPage.Word qty = p.words.stream().filter(w -> w.text.equals("12")).findFirst().orElseThrow();
        assertEquals(420, qty.x, 15);
    }

    @Test void readsAPrintedTable() throws Exception {
        assumeTrue(System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows"));
        check(PaddleOcr.read(bill()), 0);
        check(PaddleOcr.read(PaddleOcr.turn(bill(), 90)), 270);          // photographed sideways
    }
}
