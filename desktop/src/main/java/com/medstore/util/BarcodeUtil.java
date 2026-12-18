package com.medstore.util;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;

import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.oned.Code128Writer;
import javafx.embed.swing.SwingFXUtils;
import javafx.scene.image.Image;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.image.BufferedImage;
import java.util.Map;

/**
 * Generates Code128 barcode images from a string (e.g. invoice number).
 * The output is a JavaFX Image ready to drop into an ImageView.
 */
public final class BarcodeUtil {

    private static final Logger log = LoggerFactory.getLogger(BarcodeUtil.class);

    private BarcodeUtil() {}

    /**
     * Generates a Code128 barcode as a JavaFX Image.
     *
     * @param text   the text to encode (e.g. "42")
     * @param width  image width in pixels
     * @param height image height in pixels
     * @return JavaFX Image, or null on failure
     */
    public static Image generate(String text, int width, int height) {
        if (text == null || text.isBlank()) return null;
        try {
            Code128Writer writer = new Code128Writer();
            BitMatrix matrix = writer.encode(
                text,
                BarcodeFormat.CODE_128,
                width, height,
                Map.of(EncodeHintType.MARGIN, 4)
            );
            BufferedImage buffered = MatrixToImageWriter.toBufferedImage(matrix);
            return SwingFXUtils.toFXImage(buffered, null);
        } catch (Exception e) {
            log.warn("Barcode generation failed for '{}': {}", text, e.getMessage());
            return null;
        }
    }
}
