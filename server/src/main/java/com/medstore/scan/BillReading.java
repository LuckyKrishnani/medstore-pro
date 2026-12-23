package com.medstore.scan;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.List;

/**
 * What the reader returns for one bill: the fixed answer format of the design document
 * (plus where each line sits on its page, and which fields were unclear). Text is copied
 * exactly as printed; a value that is not printed or not readable is empty / 0, never guessed.
 */
public record BillReading(
        @JsonProperty("distributor") Distributor distributor,
        @JsonProperty("invoice_no") @JsonPropertyDescription("Invoice / bill number exactly as printed, empty if not printed")
        String invoiceNo,
        @JsonProperty("invoice_date") @JsonPropertyDescription("Invoice date as YYYY-MM-DD, empty if not printed or unreadable")
        String invoiceDate,
        @JsonProperty("lines") @JsonPropertyDescription("Every item line of the bill, in bill order, across all pages")
        List<Line> lines,
        @JsonProperty("totals") Totals totals,
        @JsonProperty("page_turns") @JsonPropertyDescription(
                "For each photo page whose text is not upright: how many degrees (90, 180 or 270) it must be turned "
                + "clockwise to read normally. Leave out upright pages; empty for a PDF.")
        List<PageTurn> pageTurns,
        @JsonProperty("notes") @JsonPropertyDescription("Anything unreadable or unusual, in a few short sentences; empty if nothing")
        String notes) {

    public BillReading withNotes(String newNotes) {
        return new BillReading(distributor, invoiceNo, invoiceDate, lines, totals, pageTurns, newNotes);
    }

    public record PageTurn(
            @JsonProperty("page") @JsonPropertyDescription("1-based page number") int page,
            @JsonProperty("turn_clockwise") @JsonPropertyDescription("90, 180 or 270") int turnClockwise) {}

    public record Distributor(
            @JsonProperty("name") @JsonPropertyDescription("Distributor (seller) name as printed at the top of the bill")
            String name,
            @JsonProperty("ntn") @JsonPropertyDescription("Seller's NTN, empty if not printed") String ntn,
            @JsonProperty("phone") @JsonPropertyDescription("Seller's phone number, empty if not printed") String phone) {}

    public record Line(
            @JsonProperty("name_on_bill") @JsonPropertyDescription("Product name exactly as printed, including strength and pack text")
            String nameOnBill,
            @JsonProperty("company") @JsonPropertyDescription("Manufacturer / company column, empty if not printed") String company,
            @JsonProperty("pack") @JsonPropertyDescription("Pack / packing column as printed, e.g. 10's, 1x10, 60ml; empty if not printed")
            String pack,
            @JsonProperty("item_code") @JsonPropertyDescription("Item code or barcode printed on the line, empty if none") String itemCode,
            @JsonProperty("batch") @JsonPropertyDescription("Batch number exactly as printed, empty if not printed or unreadable")
            String batch,
            @JsonProperty("expiry") @JsonPropertyDescription("Expiry as MM/YYYY, empty if not printed or unreadable") String expiry,
            @JsonProperty("qty") @JsonPropertyDescription("Billed quantity (packs), 0 if unreadable") double qty,
            @JsonProperty("bonus") @JsonPropertyDescription("Bonus / free quantity, 0 if none") double bonus,
            @JsonProperty("trade_price") @JsonPropertyDescription("Trade price (rate) per pack, 0 if unreadable") double tradePrice,
            @JsonProperty("mrp") @JsonPropertyDescription("Retail price / MRP per pack, 0 if not printed") double mrp,
            @JsonProperty("discount_pct") @JsonPropertyDescription("Line discount in percent, 0 if none") double discountPct,
            @JsonProperty("tax_pct") @JsonPropertyDescription("Line sales tax in percent, 0 if none") double taxPct,
            @JsonProperty("gross_amount") @JsonPropertyDescription("Quantity x price as printed (gross / amount before discount), 0 if not printed") double grossAmount,
            @JsonProperty("discount_amount") @JsonPropertyDescription("Line discount in rupees when the bill prints the amount, 0 if none or only a percent is printed") double discountAmount,
            @JsonProperty("sales_tax") @JsonPropertyDescription("Sales tax / GST in rupees when the bill prints the amount and it is part of the line's net, else 0") double salesTax,
            @JsonProperty("further_tax") @JsonPropertyDescription("Further / additional tax in rupees that is part of the line's net, else 0") double furtherTax,
            @JsonProperty("advance_tax") @JsonPropertyDescription("Advance / withholding income tax in rupees that is part of the line's net, else 0") double advanceTax,
            @JsonProperty("net_amount") @JsonPropertyDescription("Line net amount as printed (after discount and the taxes above), 0 if not printed") double netAmount,
            @JsonProperty("confidence") @JsonPropertyDescription("high, medium or low: how sure you are of this whole line")
            String confidence,
            @JsonProperty("unclear_fields") @JsonPropertyDescription(
                    "Fields of this line that were hard to read or are missing: any of name, batch, expiry, qty, bonus, "
                    + "tradePrice, mrp, discountPct, taxPct, net")
            List<String> unclearFields,
            @JsonProperty("page") @JsonPropertyDescription("1-based page number the line is on") int page,
            @JsonProperty("x_left") @JsonPropertyDescription(
                    "The line's box on the page image exactly as you received it (even if the photo is sideways): "
                    + "left edge in pixels from the left; 0 for a PDF") int xLeft,
            @JsonProperty("x_right") @JsonPropertyDescription("Right edge of the line's box in pixels; 0 for a PDF") int xRight,
            @JsonProperty("y_top") @JsonPropertyDescription("Top edge of the line's box in pixels from the top; 0 for a PDF")
            int yTop,
            @JsonProperty("y_bottom") @JsonPropertyDescription("Bottom edge of the line's box in pixels; 0 for a PDF")
            int yBottom) {}

    public record Totals(
            @JsonProperty("gross") @JsonPropertyDescription("Gross / sub-total of the item lines as printed, 0 if not printed") double gross,
            @JsonProperty("discount") @JsonPropertyDescription("Total of the line discounts as printed, 0 if none") double discount,
            @JsonProperty("tax") @JsonPropertyDescription("Total sales tax included in the line amounts, 0 if none") double tax,
            @JsonProperty("extra_charges") @JsonPropertyDescription(
                    "Amounts added to the whole invoice after the item lines and included in the net payable: advance / "
                    + "withholding income tax (e.g. u/s 236G or 236H), freight, other charges. 0 if none")
            double extraCharges,
            @JsonProperty("invoice_discount") @JsonPropertyDescription(
                    "Discount taken off the whole invoice after the item lines (not the line discounts). 0 if none")
            double invoiceDiscount,
            @JsonProperty("net") @JsonPropertyDescription(
                    "This invoice's total payable as printed (Invoice total / Bill amount), 0 if not printed. "
                    + "Never include a previous or old balance.") double net,
            @JsonProperty("previous_balance") @JsonPropertyDescription(
                    "Previous / old balance printed on the bill, 0 if none. It is not part of this invoice.")
            double previousBalance,
            @JsonProperty("item_count") @JsonPropertyDescription(
                    "Number of items the bill says it has (\"Items: 10\", item count next to the bill amount), 0 if not printed")
            int itemCount) {}
}
