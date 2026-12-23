package com.medstore.model;

import java.util.ArrayList;
import java.util.List;

/**
 * One bill page as read by the PC's own text reader, sent with the upload so the server can
 * read the bill without any online service. Positions are in pixels of the page turned upright.
 */
public class OcrPage {
    /** 1-based page within its file (a PDF has several). */
    public int page = 1;
    /** How far the photo was turned clockwise (0, 90, 180, 270) to read it upright. */
    public int turn;
    /** Size of the upright page the positions refer to. */
    public double width, height;
    public List<Word> words = new ArrayList<>();

    public static class Word {
        public String text;
        /** Left, top, width and height in pixels of the upright page. */
        public double x, y, w, h;
        /** The reader's own line number: words of one line belong together. */
        public int line;

        public Word() {}
        public Word(String text, double x, double y, double w, double h, int line) {
            this.text = text; this.x = x; this.y = y; this.w = w; this.h = h; this.line = line;
        }
    }
}
