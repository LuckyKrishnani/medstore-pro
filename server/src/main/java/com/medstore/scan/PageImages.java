package com.medstore.scan;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks uploaded bill files and prepares photos for the reader.
 *
 * Photos are scaled to the size the reader works at (long edge ≤ 2576 px and ≤ 4784 tiles of
 * 28 × 28 px) and stored at exactly that size, so the line positions the reader returns can be
 * drawn on the stored image without converting coordinates.
 */
public final class PageImages {

    public static final int MAX_PAGES = 10;
    public static final long MAX_BYTES = 20L * 1024 * 1024;

    static final int MAX_EDGE = 2576;
    static final int MAX_TILES = 4784;

    private PageImages() {}

    public enum Kind { JPEG, PNG, BMP, GIF, TIFF, PDF, UNKNOWN }

    public static Kind kind(byte[] b) {
        if (b.length >= 4 && b[0] == '%' && b[1] == 'P' && b[2] == 'D' && b[3] == 'F') return Kind.PDF;
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return Kind.JPEG;
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return Kind.PNG;
        if (b.length >= 2 && b[0] == 'B' && b[1] == 'M') return Kind.BMP;
        if (b.length >= 4 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F') return Kind.GIF;
        if (b.length >= 4 && ((b[0] == 'I' && b[1] == 'I' && b[2] == 42) || (b[0] == 'M' && b[1] == 'M' && b[3] == 42))) return Kind.TIFF;
        return Kind.UNKNOWN;
    }

    /** Pages in a PDF (counted from its page objects; good enough to enforce the limit). */
    public static int pdfPages(byte[] pdf) {
        String s = new String(pdf, StandardCharsets.ISO_8859_1);
        Matcher m = Pattern.compile("/Type\\s*/Page(?![a-zA-Z])").matcher(s);
        int n = 0;
        while (m.find()) n++;
        return Math.max(n, 1);
    }

    /** A photo scaled to the reader's size, as JPEG. */
    public record Prepared(byte[] jpeg, int width, int height) {}

    public static Prepared prepare(byte[] data) throws IOException {
        BufferedImage src = ImageIO.read(new ByteArrayInputStream(data));
        if (src == null) throw new IOException("not a readable image");
        int[] size = readerSize(src.getWidth(), src.getHeight());
        BufferedImage out = new BufferedImage(size[0], size[1], BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setColor(java.awt.Color.WHITE);
            g.fillRect(0, 0, size[0], size[1]);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(src, 0, 0, size[0], size[1], null);
        } finally {
            g.dispose();
        }
        return new Prepared(jpeg(out, 0.88f), size[0], size[1]);
    }

    /** A stored page turned clockwise by 90, 180 or 270 degrees (sideways phone photos). */
    public static Prepared rotate(byte[] jpegData, int degrees) throws IOException {
        int turns = Math.floorMod(degrees / 90, 4);
        BufferedImage src = ImageIO.read(new ByteArrayInputStream(jpegData));
        if (src == null) throw new IOException("not a readable image");
        int w = src.getWidth(), h = src.getHeight();
        if (turns == 0) return new Prepared(jpegData, w, h);
        int nw = turns % 2 == 1 ? h : w, nh = turns % 2 == 1 ? w : h;
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            java.awt.geom.AffineTransform t = new java.awt.geom.AffineTransform();
            switch (turns) {
                case 1 -> { t.translate(h, 0); t.rotate(Math.PI / 2); }
                case 2 -> { t.translate(w, h); t.rotate(Math.PI); }
                default -> { t.translate(0, w); t.rotate(-Math.PI / 2); }
            }
            g.drawImage(src, t, null);
        } finally {
            g.dispose();
        }
        return new Prepared(jpeg(out, 0.88f), nw, nh);
    }

    /**
     * Where a row of the bill lands after the page is turned clockwise: the row's box in the photo as
     * received (x from left to right, y from top to bottom) gives its top and bottom on the upright page.
     */
    public static int[] rotatedRow(int degrees, int width, int height, int xLeft, int xRight, int yTop, int yBottom) {
        return switch (Math.floorMod(degrees / 90, 4)) {
            case 1 -> new int[]{xLeft, xRight};                       // (x, y) → (h − y, x)
            case 2 -> new int[]{height - yBottom, height - yTop};     // (x, y) → (w − x, h − y)
            case 3 -> new int[]{width - xRight, width - xLeft};       // (x, y) → (y, w − x)
            default -> new int[]{yTop, yBottom};
        };
    }

    /** The largest size with the same shape that fits both reader limits (the API's own rule). */
    static int[] readerSize(int width, int height) {
        if (fits(width, height)) return new int[]{width, height};
        if (height > width) {
            int[] r = readerSize(height, width);
            return new int[]{r[1], r[0]};
        }
        double aspect = (double) width / height;
        int lo = 1, hi = width;
        while (lo + 1 < hi) {
            int mid = (lo + hi) / 2;
            if (fits(mid, Math.max((int) Math.rint(mid / aspect), 1))) lo = mid; else hi = mid;
        }
        return new int[]{lo, Math.max((int) Math.rint(lo / aspect), 1)};
    }

    private static boolean fits(int w, int h) {
        int tw = (w + 27) / 28, th = (h + 27) / 28;
        return tw * 28 <= MAX_EDGE && th * 28 <= MAX_EDGE && tw * th <= MAX_TILES;
    }

    private static byte[] jpeg(BufferedImage img, float quality) throws IOException {
        ImageWriter w = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(bos)) {
            w.setOutput(ios);
            ImageWriteParam p = w.getDefaultWriteParam();
            p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            p.setCompressionQuality(quality);
            w.write(null, new IIOImage(img, null, null), p);
        } finally {
            w.dispose();
        }
        return bos.toByteArray();
    }
}
