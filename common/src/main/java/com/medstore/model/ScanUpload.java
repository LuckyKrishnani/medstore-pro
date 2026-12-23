package com.medstore.model;

import java.util.List;

/** One file of a bill sent for reading: a photo (JPG, PNG …) or a PDF, Base64-encoded. */
public class ScanUpload {
    public String fileName;
    public String data;
    /** The file as read by the PC's own text reader (one entry per page); null when that reader is not there. */
    public List<OcrPage> ocr;

    public ScanUpload() {}
    public ScanUpload(String fileName, String data) { this.fileName = fileName; this.data = data; }
}
