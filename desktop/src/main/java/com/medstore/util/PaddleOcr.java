package com.medstore.util;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import com.medstore.model.OcrPage;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Reads the text of a bill photo with the PaddleOCR models that come with the app (Apache 2.0): free,
 * offline, no key. Reads the small, soft text of photos sent over WhatsApp, where Windows' own reader
 * finds almost nothing.
 * <ol>
 *   <li>the detector marks where text is, piece by piece;</li>
 *   <li>each piece is cut out level and read by the recogniser, with the place of every letter, so two
 *       table cells found as one piece still come out as two words;</li>
 *   <li>a photo taken sideways or upside down is tried in the other directions.</li>
 * </ol>
 */
public final class PaddleOcr {

    /** A piece of text on the page: centre line from (x0,yc0) to (x1,yc1), height h. */
    private record Piece(double x0, double x1, double yc, double slope, double h) {}

    /** What a piece says, where each letter is, and how sure the recogniser is. */
    private record Said(Piece piece, String text, List<Double> at, double sure) {}

    private static final int REC_H = 48;
    /** Half the machine at most: the counter keeps working while bills are read. */
    private static final int THREADS = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
    private static PaddleOcr instance;

    private final OrtEnvironment env;
    private final OrtSession det, rec;
    private final String[] letters;

    private PaddleOcr() throws OrtException, IOException {
        env = OrtEnvironment.getEnvironment();
        try (OrtSession.SessionOptions o = new OrtSession.SessionOptions()) {
            o.setIntraOpNumThreads(THREADS);
            det = env.createSession(model("/ocr/det.onnx"), o);
        }
        try (OrtSession.SessionOptions o = new OrtSession.SessionOptions()) {
            o.setIntraOpNumThreads(1);                 // many small pieces: read side by side, one thread each
            rec = env.createSession(model("/ocr/rec.onnx"), o);
        }
        letters = rec.getMetadata().getCustomMetadata().get("character").split("\n", -1);
    }

    private static byte[] model(String path) throws IOException {
        try (InputStream in = PaddleOcr.class.getResourceAsStream(path)) {
            if (in == null) throw new IOException("text reader model missing: " + path);
            return in.readAllBytes();
        }
    }

    private static synchronized PaddleOcr get() throws OrtException, IOException {
        if (instance == null) instance = new PaddleOcr();
        return instance;
    }

    /** The photo as read, in pixels of the photo turned upright. */
    public static synchronized OcrPage read(BufferedImage photo) throws Exception {
        PaddleOcr o = get();
        int turn = o.direction(photo);
        BufferedImage img = turn == 0 ? photo : turn(photo, turn);
        OcrPage p = new OcrPage();
        p.turn = turn;
        p.width = img.getWidth();
        p.height = img.getHeight();
        p.words = o.readUpright(img);
        return p;
    }

    /**
     * How far to turn the photo to read it. Lines of text are wide when the page is level and tall when it
     * lies on its side; which of the two ways is up shows from reading a few long pieces both ways.
     */
    private int direction(BufferedImage photo) throws OrtException {
        int wide = 0, tall = 0;
        for (double[] a : areas(map(photo, 1280, new double[2]))) { if (a[2] > 1.5 * a[3]) wide++; else if (a[3] > 1.5 * a[2]) tall++; }
        int[] ways = tall > wide ? new int[]{270, 90} : new int[]{0, 180};
        double first = sample(turn(photo, ways[0])), second = sample(turn(photo, ways[1]));
        return second > first ? ways[1] : ways[0];
    }

    /** How sure the recogniser is about the longest pieces of text of a photo held this way. */
    private double sample(BufferedImage img) throws OrtException {
        List<Piece> pieces = pieces(img, 1280);
        pieces.sort(Comparator.comparingDouble(p -> -(Math.min(12, (p.x1 - p.x0) / p.h) * 100 + p.h)));
        List<Piece> some = pieces.subList(0, Math.min(12, pieces.size()));
        if (some.isEmpty()) return 0;
        return recognise(img, some).stream().mapToDouble(s -> s == null ? 0 : s.sure).average().orElse(0);
    }

    private List<OcrPage.Word> readUpright(BufferedImage img) throws OrtException {
        // enlarged so that small print is big enough for the detector
        double longEdge = Math.max(img.getWidth(), img.getHeight());
        List<Piece> pieces = pieces(img, (int) Math.min(Integer.getInteger("ocr.long", 3200), Math.max(1600, longEdge * 2)));
        List<Double> slopes = new ArrayList<>();
        for (Piece p : pieces) if (p.x1 - p.x0 > 5 * p.h) slopes.add(p.slope);
        Collections.sort(slopes);
        double tilt = slopes.isEmpty() ? 0 : slopes.get(slopes.size() / 2);

        List<OcrPage.Word> words = new ArrayList<>();
        int line = 0;
        for (Said s : recognise(img, pieces)) {
            line++;
            if (s != null && s.sure >= 0.4) split(s, tilt, img.getWidth(), words, line);
        }
        return words;
    }

    // ── where the text is ────────────────────────────────────────────────────

    private float[][] map(BufferedImage img, int longEdge, double[] scale) throws OrtException {
        double k = longEdge / (double) Math.max(img.getWidth(), img.getHeight());
        int w = Math.max(32, (int) Math.round(img.getWidth() * k / 32) * 32), h = Math.max(32, (int) Math.round(img.getHeight() * k / 32) * 32);
        scale[0] = w / (double) img.getWidth();
        scale[1] = h / (double) img.getHeight();
        BufferedImage s = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = s.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(img, 0, 0, w, h, null);
        g.dispose();
        int[] px = s.getRGB(0, 0, w, h, null, 0, w);
        FloatBuffer in = direct(3 * w * h);
        for (int i = 0; i < px.length; i++) {
            in.put(i, ((px[i] & 255) / 255f - 0.485f) / 0.229f);
            in.put(i + w * h, ((px[i] >> 8 & 255) / 255f - 0.456f) / 0.224f);
            in.put(i + 2 * w * h, ((px[i] >> 16 & 255) / 255f - 0.406f) / 0.225f);
        }
        try (OnnxTensor t = OnnxTensor.createTensor(env, in, new long[]{1, 3, h, w});
             OrtSession.Result r = det.run(Map.of(det.getInputNames().iterator().next(), t))) {
            FloatBuffer out = ((OnnxTensor) r.get(0)).getFloatBuffer();
            float[][] m = new float[h][w];
            for (float[] line : m) out.get(line);
            return m;
        }
    }

    /** Connected areas of the detector's map: {x, y, w, h, count, then the sums for a line fit}. */
    private static List<double[]> areas(float[][] m) {
        int h = m.length, w = m[0].length;
        boolean[] seen = new boolean[w * h];
        int[] stack = new int[w * h];
        List<double[]> out = new ArrayList<>();
        for (int s = 0; s < w * h; s++) {
            if (seen[s] || m[s / w][s % w] <= 0.3f) continue;
            int top = 0;
            stack[top++] = s;
            seen[s] = true;
            double n = 0, sx = 0, sy = 0, sxx = 0, sxy = 0, p = 0;
            int x0 = w, x1 = 0, y0 = h, y1 = 0;
            while (top > 0) {
                int c = stack[--top], x = c % w, y = c / w;
                n++; sx += x; sy += y; sxx += (double) x * x; sxy += (double) x * y; p += m[y][x];
                x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y);
                if (x > 0 && !seen[c - 1] && m[y][x - 1] > 0.3f) { seen[c - 1] = true; stack[top++] = c - 1; }
                if (x < w - 1 && !seen[c + 1] && m[y][x + 1] > 0.3f) { seen[c + 1] = true; stack[top++] = c + 1; }
                if (y > 0 && !seen[c - w] && m[y - 1][x] > 0.3f) { seen[c - w] = true; stack[top++] = c - w; }
                if (y < h - 1 && !seen[c + w] && m[y + 1][x] > 0.3f) { seen[c + w] = true; stack[top++] = c + w; }
            }
            if (n < 12 || p / n < 0.5) continue;
            out.add(new double[]{x0, y0, x1 - x0 + 1, y1 - y0 + 1, n, sx / n, sy / n, sxx / n, sxy / n});
        }
        return out;
    }

    private List<Piece> pieces(BufferedImage img, int longEdge) throws OrtException {
        double[] k = new double[2];
        List<Piece> out = new ArrayList<>();
        for (double[] a : areas(map(img, longEdge, k))) {
            double w = a[2], varX = a[7] - a[5] * a[5];
            double slope = w > 3 * a[3] || w > 60 ? (a[8] - a[5] * a[6]) / Math.max(1e-6, varX) : 0;
            if (Math.abs(slope) > 0.3) slope = 0;
            double thick = a[4] / w;                                  // the detector marks a shrunken core of the text
            double grow = thick * w * 1.6 / (2 * (thick + w));
            double h = thick + 2 * grow;
            if (h < 5 || w < 4) continue;
            out.add(new Piece((a[0] - grow) / k[0], (a[0] + w + grow) / k[0],
                    (a[6] + slope * (a[0] + w / 2 - a[5])) / k[1], slope * k[0] / k[1], h / k[1]));
        }
        return out;
    }

    // ── what it says ─────────────────────────────────────────────────────────

    /** The text of each piece (null: nothing there), in the same order. */
    private List<Said> recognise(BufferedImage img, List<Piece> pieces) throws OrtException {
        int iw = img.getWidth(), ih = img.getHeight();
        int[] px = img.getRGB(0, 0, iw, ih, null, 0, iw);
        ExecutorService pool = Executors.newFixedThreadPool(THREADS, r -> {
            Thread t = new Thread(r, "bill-ocr");
            t.setDaemon(true);
            return t;
        });
        try {
            List<Future<Said>> jobs = new ArrayList<>();
            for (Piece p : pieces) jobs.add(pool.submit(() -> recognise(px, iw, ih, p)));
            List<Said> out = new ArrayList<>();
            for (Future<Said> j : jobs) out.add(j.get());
            return out;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new OrtException("interrupted");
        } catch (ExecutionException e) {
            throw new OrtException("text could not be read: " + e.getCause());
        } finally {
            pool.shutdownNow();
        }
    }

    private Said recognise(int[] px, int iw, int ih, Piece p) throws OrtException {
        int w = (int) Math.max(32, Math.min(1600, Math.ceil((p.x1 - p.x0) / p.h * REC_H)));
        FloatBuffer in = direct(3 * REC_H * w);
        cut(px, iw, ih, p, w, in);
        try (OnnxTensor t = OnnxTensor.createTensor(env, in, new long[]{1, 3, REC_H, w});
             OrtSession.Result r = rec.run(Map.of(rec.getInputNames().iterator().next(), t))) {
            OnnxTensor o = (OnnxTensor) r.get(0);
            long[] shape = o.getInfo().getShape();
            int steps = (int) shape[1], classes = (int) shape[2];
            FloatBuffer out = o.getFloatBuffer();
            double perStep = (p.x1 - p.x0) / steps;                  // photo pixels per step
            StringBuilder sb = new StringBuilder();
            List<Double> at = new ArrayList<>();
            double conf = 0;
            int before = 0;
            for (int s = 0; s < steps; s++) {
                int v = s * classes, b = 0;
                for (int c = 1; c < classes; c++) if (out.get(v + c) > out.get(v + b)) b = c;
                if (b != 0 && b != before) {
                    String ch = b - 1 < letters.length && !letters[b - 1].isEmpty() ? letters[b - 1] : " ";
                    sb.append(ch.charAt(0));
                    at.add(p.x0 + (s + 0.5) * perStep);
                    conf += out.get(v + b);
                }
                before = b;
            }
            return sb.isEmpty() ? null : new Said(p, sb.toString(), at, conf / sb.length());
        }
    }

    private static FloatBuffer direct(int floats) {
        return ByteBuffer.allocateDirect(floats * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    /** One piece → its words: at blanks, and where two letters are far apart (neighbouring table cells). */
    private static void split(Said said, double tilt, int width, List<OcrPage.Word> words, int line) {
        String sb = said.text;
        List<Double> at = said.at;
        Piece p = said.piece;
        List<Double> gaps = new ArrayList<>();
        for (int i = 1; i < at.size(); i++) gaps.add(at.get(i) - at.get(i - 1));
        Collections.sort(gaps);
        double letter = gaps.isEmpty() ? p.h * 0.5 : Math.max(p.h * 0.25, gaps.get(gaps.size() / 2));
        int from = 0;
        for (int i = 0; i <= sb.length(); i++) {
            boolean blank = i < sb.length() && Character.isWhitespace(sb.charAt(i));
            boolean far = i > from && i < sb.length() && at.get(i) - at.get(i - 1) > Math.max(2.6 * letter, 1.1 * p.h);
            if (i == sb.length() || blank || far) {
                if (i > from) {
                    double l = from == 0 ? p.x0 : at.get(from) - letter / 2, r = i == sb.length() ? p.x1 : at.get(i - 1) + letter / 2;
                    double mid = (l + r) / 2, yc = p.yc + p.slope * (mid - (p.x0 + p.x1) / 2) - tilt * (mid - width / 2.0);
                    words.add(new OcrPage.Word(plain(sb.substring(from, i)), l, yc - p.h / 2, Math.max(1, r - l), p.h, line));
                }
                from = blank ? i + 1 : i;
            }
        }
    }

    /** Full-width signs of the recogniser's alphabet as ordinary ones. */
    static String plain(String s) {
        StringBuilder sb = new StringBuilder();
        for (char c : s.toCharArray()) sb.append(c >= 0xFF01 && c <= 0xFF5E ? (char) (c - 0xFEE0) : c == '。' ? '.' : c == '、' ? ',' : c);
        return sb.toString();
    }

    /** The piece cut out of the photo along its own slope, 48 px high, into the recogniser's input. */
    private static void cut(int[] px, int iw, int ih, Piece p, int w, FloatBuffer in) {
        double k = p.h / REC_H, mid = (p.x0 + p.x1) / 2;
        int plane = REC_H * w;
        for (int y = 0; y < REC_H; y++) for (int x = 0; x < w; x++) {
            double sx = p.x0 + (x + 0.5) * (p.x1 - p.x0) / w - 0.5, sy = p.yc + p.slope * (sx - mid) + (y + 0.5 - REC_H / 2.0) * k - 0.5;
            int x0 = (int) Math.floor(sx), y0 = (int) Math.floor(sy);
            double fx = sx - x0, fy = sy - y0, b = 0, g = 0, r = 0;
            for (int j = 0; j < 2; j++) for (int i = 0; i < 2; i++) {
                int c = px[Math.max(0, Math.min(ih - 1, y0 + j)) * iw + Math.max(0, Math.min(iw - 1, x0 + i))];
                double q = (i == 0 ? 1 - fx : fx) * (j == 0 ? 1 - fy : fy);
                b += q * (c & 255); g += q * (c >> 8 & 255); r += q * (c >> 16 & 255);
            }
            int at = y * w + x;
            in.put(at, (float) (b / 127.5 - 1));
            in.put(at + plane, (float) (g / 127.5 - 1));
            in.put(at + 2 * plane, (float) (r / 127.5 - 1));
        }
    }

    static BufferedImage turn(BufferedImage in, int deg) {
        int w = in.getWidth(), h = in.getHeight();
        BufferedImage out = new BufferedImage(deg % 180 == 0 ? w : h, deg % 180 == 0 ? h : w, BufferedImage.TYPE_INT_RGB);
        int[] row = new int[w];
        for (int y = 0; y < h; y++) {
            in.getRGB(0, y, w, 1, row, 0, w);
            for (int x = 0; x < w; x++) switch (deg) {
                case 90 -> out.setRGB(h - 1 - y, x, row[x]);
                case 180 -> out.setRGB(w - 1 - x, h - 1 - y, row[x]);
                case 270 -> out.setRGB(y, w - 1 - x, row[x]);
                default -> out.setRGB(x, y, row[x]);
            }
        }
        return out;
    }
}
