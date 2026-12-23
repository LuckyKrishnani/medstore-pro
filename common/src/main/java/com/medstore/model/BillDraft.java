package com.medstore.model;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * A distributor bill read from a photo or PDF, waiting for a person to check it
 * ("MedStore Pro — automatic purchase entry from distributor bill photos", 17-Dec-2026).
 *
 * A draft lives only in {@code bill_scans}: no stock, price, supplier balance or medicine
 * changes until someone presses Save purchase on the review screen. Deleting it leaves nothing behind.
 *
 * Fields under "as printed" are what the reader saw on the bill; the review screen lets staff
 * correct them. Fields under "facts" are filled by the server (last purchase price, the same
 * batch already in stock, an earlier purchase with this invoice number) and feed {@link BillChecks}.
 */
public class BillDraft {

    /** One clear winner. */
    public static final String MATCHED = "MATCHED";
    /** Two or more close candidates: shown in a list, never picked automatically. */
    public static final String CHECK = "CHECK";
    /** Nothing in the records matches. */
    public static final String NEW = "NEW";

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_SAVED = "SAVED";
    /** Pages stored; the reader is still working. */
    public static final String STATUS_READING = "READING";
    /** The reader could not read the bill (the message is in readerNotes). */
    public static final String STATUS_FAILED = "FAILED";
    /**
     * The reading service could not be reached (no internet, busy, down). Pages are kept and the server
     * tries again by itself; the person can also enter the bill by hand at any time.
     */
    public static final String STATUS_WAITING = "WAITING";

    public long scanId;
    public String status = STATUS_DRAFT;
    public String branchCode;
    public String uploadedBy;
    public LocalDateTime uploadedAt;
    public List<Page> pages = new ArrayList<>();

    // ── as printed ────────────────────────────────────────────────────────────
    public String distributorName;
    public String distributorNtn;
    public String distributorPhone;
    public String invoiceNo;
    public LocalDate invoiceDate;
    public BigDecimal billGross;
    public BigDecimal billDiscount;
    public BigDecimal billTax;
    public BigDecimal billNet;
    /** Added to the whole invoice after the lines: advance / withholding income tax (u/s 236G/236H), freight. */
    public BigDecimal billExtraCharges;
    /** Taken off the whole invoice after the lines (not the line discounts). */
    public BigDecimal billInvoiceDiscount;
    /** Number of items the bill says it has ("Items: 10"), 0 if not printed. */
    public int billItemCount;
    /** Anything the reader found unreadable or unusual. */
    public String readerNotes;
    /** Entered by hand from the photo (the reader was off, unreachable or could not read it). */
    public boolean manual;
    /** WAITING: how many reads were tried and when the server tries next. */
    public int readTries;
    public LocalDateTime nextTry;

    // ── distributor ───────────────────────────────────────────────────────────
    public String distributorMatch;
    /** How the distributor was found: NTN, PHONE or NAME. */
    public String distributorMatchedBy;
    public long supplierId;
    public String supplierName;
    public List<Choice> supplierChoices = new ArrayList<>();
    /** The person chose "create this distributor" (made only when the purchase is saved). */
    public boolean createDistributor;

    // ── facts (server) ────────────────────────────────────────────────────────
    /** Purchase number already entered with this distributor + invoice number. */
    public String duplicateOf;

    // ── entered on the review screen ──────────────────────────────────────────
    public String paymentMethod = "CREDIT";
    public BigDecimal amountPaid;
    /** Why a difference between the lines and the bill total is accepted (Branch Head PIN). */
    public String totalsNote;
    public String notes;
    /** The purchase's date as chosen on the Purchase screen; null = the day it is saved. */
    public LocalDate purchaseDate;

    // ── after saving ──────────────────────────────────────────────────────────
    public long purchaseId;
    public String purchaseNumber;

    public List<Line> lines = new ArrayList<>();

    /** A page as stored on the server. Images are kept at the size the reader saw them. */
    public static class Page {
        public int number;
        public String mediaType;
        public int width;
        public int height;
        public String fileName;
    }

    /** A candidate distributor or medicine. */
    public static class Choice {
        public long id;
        public String name;
        /** Company, pack, stock … shown next to the name. */
        public String detail;
        public double score;

        public Choice() {}
        public Choice(long id, String name, String detail, double score) {
            this.id = id; this.name = name; this.detail = detail; this.score = score;
        }
        @Override public String toString() { return detail == null || detail.isBlank() ? name : name + "  ·  " + detail; }
    }

    /** One line of the bill, in bill order. */
    public static class Line {
        public int no;

        // as printed
        public String nameOnBill;
        public String company;
        public String pack;
        public String itemCode;
        public String batch;
        public LocalDate expiry;
        /** Typed by a person (bills hardly print it). */
        public String mfgDate;
        public BigDecimal qty;
        public BigDecimal bonus;
        public BigDecimal tradePrice;
        public BigDecimal mrp;
        /** The bill prints no MRP: this is the MRP on record for the medicine. */
        public boolean mrpFromRecord;
        public BigDecimal discountPct;
        public BigDecimal taxPct;
        /** Amounts in rupees as printed on the line; null = not printed (then the % above counts). */
        public BigDecimal discountAmt;
        public BigDecimal salesTaxAmt;
        public BigDecimal furtherTaxAmt;
        public BigDecimal advanceTaxAmt;
        /** Qty × price as printed on the bill (compared with the worked out one). */
        public BigDecimal printedGross;
        /** Line net as printed on the bill (compared with qty × price − discount + tax). */
        public BigDecimal printedNet;
        /** high / medium / low, from the reader. */
        public String confidence;
        /** Fields the reader could not read clearly (names as in {@link Field}). */
        public List<String> unclear = new ArrayList<>();
        /** Fields a person has looked at and confirmed. */
        public List<String> confirmed = new ArrayList<>();
        /** Where the line is on its page (pixels of the stored page image; 0 = unknown). */
        public int page;
        public int yTop;
        public int yBottom;

        // selling price to set (defaults to the MRP)
        public BigDecimal salePrice;

        // match
        public String match;
        /** ALIAS, BARCODE or NAME. */
        public String matchedBy;
        public long medicineId;
        public String medicineName;
        public String medicineCompany;
        public int packSize;
        public int stripsPerPack;
        public List<Choice> candidates = new ArrayList<>();

        // a new medicine, created only when the purchase is saved
        public String newName;
        public String newCompany;
        public int newPackSize;
        public int newStripsPerPack;

        // facts (server)
        public BigDecimal lastPrice;
        public String lastPurchaseNo;
        /** Expiry of the same batch number already in stock, if it differs. */
        public LocalDate stockBatchExpiry;
        /** The person chose: that batch is this one, correct its expiry. */
        public boolean correctExpiry;

        public boolean isConfirmed(String field) { return confirmed.contains(field); }
        public void confirm(String field) { if (!confirmed.contains(field)) confirmed.add(field); }

        /** qty × trade price − discount + taxes, as the purchase will record it. */
        public BigDecimal net() {
            return gross().subtract(discount()).add(taxes()).setScale(2, RoundingMode.HALF_UP);
        }

        /** Discount in rupees: the amount on the bill, or the % of the gross. */
        public BigDecimal discount() {
            if (discountAmt != null) return discountAmt.setScale(2, RoundingMode.HALF_UP);
            return gross().multiply(z(discountPct)).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        }

        /** Sales tax in rupees: the amount on the bill, or the % of the value after discount. */
        public BigDecimal salesTax() {
            if (salesTaxAmt != null) return salesTaxAmt.setScale(2, RoundingMode.HALF_UP);
            return gross().subtract(discount()).multiply(z(taxPct)).divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        }

        /** Sales tax, further tax and advance tax of the line, in rupees. */
        public BigDecimal taxes() {
            return salesTax().add(z(furtherTaxAmt)).add(z(advanceTaxAmt)).setScale(2, RoundingMode.HALF_UP);
        }

        /** qty × trade price (before discount and tax). */
        public BigDecimal gross() {
            return z(qty).multiply(z(tradePrice)).setScale(2, RoundingMode.HALF_UP);
        }

        /** What a pack really costs once bonus, discount and tax are counted. */
        public BigDecimal netCostPerPack() {
            BigDecimal packs = z(qty).add(z(bonus));
            if (packs.signum() <= 0) return BigDecimal.ZERO;
            return net().divide(packs, 2, RoundingMode.HALF_UP);
        }

        /** The medicine the purchase will use: the matched one, or the new one. */
        public String displayName() {
            if (medicineId > 0 && medicineName != null) return medicineName;
            if (NEW.equals(match) && newName != null && !newName.isBlank()) return newName + " (new)";
            return "";
        }
    }

    /** Field names used in {@link Line#unclear}, {@link Line#confirmed} and {@link BillChecks.Issue#field}. */
    public static final class Field {
        public static final String NAME = "name";
        public static final String MEDICINE = "medicine";
        public static final String NEW_MEDICINE = "newMedicine";
        public static final String BATCH = "batch";
        public static final String EXPIRY = "expiry";
        public static final String QTY = "qty";
        public static final String BONUS = "bonus";
        public static final String TRADE_PRICE = "tradePrice";
        public static final String MRP = "mrp";
        public static final String GROSS = "gross";
        public static final String DISCOUNT = "discountPct";
        public static final String TAX = "taxPct";
        public static final String NET = "net";
        public static final String SALE_PRICE = "salePrice";
        /** The whole line (the reader marked it low confidence). */
        public static final String LINE = "line";
        // header
        public static final String DISTRIBUTOR = "distributor";
        public static final String INVOICE_NO = "invoiceNo";
        public static final String INVOICE_DATE = "invoiceDate";
        public static final String BILL_NET = "billNet";
        public static final String TOTALS = "totals";
        private Field() {}
    }

    static BigDecimal z(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }
}
