package com.medstore.scan;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/** Sideways bill photos are turned upright, and each row's highlight moves with them. */
class PageImagesTest {

    private static byte[] jpeg(int w, int h, int markX, int markY) throws Exception {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        var g = img.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.setColor(Color.BLACK);
        g.fillRect(markX, markY, 20, 20);   // a black square to follow
        g.dispose();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        ImageIO.write(img, "jpg", b);
        return b.toByteArray();
    }

    private static boolean dark(BufferedImage img, int x, int y) {
        return (img.getRGB(x, y) & 0xFF) < 80;
    }

    @Test
    void turningSwapsTheSizeAndMovesTheContent() throws Exception {
        // 300 wide × 200 high, mark near the top-left corner (10..30, 10..30)
        byte[] src = jpeg(300, 200, 10, 10);
        PageImages.Prepared cw = PageImages.rotate(src, 90);
        assertEquals(200, cw.width());
        assertEquals(300, cw.height());
        BufferedImage a = ImageIO.read(new ByteArrayInputStream(cw.jpeg()));
        assertTrue(dark(a, 200 - 20, 20), "top-left goes to top-right after a clockwise turn");

        PageImages.Prepared half = PageImages.rotate(src, 180);
        BufferedImage b = ImageIO.read(new ByteArrayInputStream(half.jpeg()));
        assertEquals(300, half.width());
        assertTrue(dark(b, 300 - 20, 200 - 20), "top-left goes to bottom-right after a half turn");

        PageImages.Prepared ccw = PageImages.rotate(src, 270);
        BufferedImage c = ImageIO.read(new ByteArrayInputStream(ccw.jpeg()));
        assertTrue(dark(c, 20, 300 - 20), "top-left goes to bottom-left after three quarter turns");
    }

    @Test
    void rowBoxFollowsTheTurn() {
        // photo 1599 × 899 (W × H) where a row is a vertical strip x 400..440
        assertArrayEquals(new int[]{400, 440}, PageImages.rotatedRow(90, 1599, 899, 400, 440, 0, 899));
        assertArrayEquals(new int[]{1159, 1199}, PageImages.rotatedRow(270, 1599, 899, 400, 440, 0, 899));
        assertArrayEquals(new int[]{799, 849}, PageImages.rotatedRow(180, 1599, 899, 0, 1599, 50, 100));
        assertArrayEquals(new int[]{50, 100}, PageImages.rotatedRow(0, 1599, 899, 0, 1599, 50, 100));
    }
}
