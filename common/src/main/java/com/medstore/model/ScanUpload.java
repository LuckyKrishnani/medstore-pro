package com.medstore.model;

/** One file of a bill sent for reading: a photo (JPG, PNG …) or a PDF, Base64-encoded. */
public class ScanUpload {
    public String fileName;
    public String data;

    public ScanUpload() {}
    public ScanUpload(String fileName, String data) { this.fileName = fileName; this.data = data; }
}
