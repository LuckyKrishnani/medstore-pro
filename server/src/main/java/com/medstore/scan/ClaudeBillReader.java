package com.medstore.scan;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonSchemaLocalValidation;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.BadRequestException;
import com.anthropic.errors.PermissionDeniedException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.errors.UnauthorizedException;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaBase64ImageSource;
import com.anthropic.models.beta.messages.BetaBase64PdfSource;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaImageBlockParam;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaRequestDocumentBlock;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.anthropic.models.beta.messages.StructuredMessage;
import com.anthropic.models.beta.messages.StructuredMessageCreateParams;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

/**
 * Reads bills with Claude (vision) on the cloud server. The API key lives only in the server's
 * environment, never on branch PCs.
 *
 * The answer format is fixed by a JSON schema ({@link BillReading}); a bad answer is retried once.
 * Refusals are routed to a fallback model by the API (server-side fallbacks).
 */
final class ClaudeBillReader implements BillReader {

    private static final Logger log = LoggerFactory.getLogger(ClaudeBillReader.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    static final String DEFAULT_MODEL = "claude-opus-5-5";

    static final String SYSTEM = """
            You read distributor (wholesaler) invoices for a pharmacy in Pakistan and copy them into a fixed \
            JSON format. A person checks your answer against the photo before anything reaches stock, so an \
            empty field is far better than a guessed one: a wrong batch number or expiry goes into the \
            pharmacy's stock records and can lead to expired medicine being sold.

            Rules:
            - Copy text exactly as printed: names, batch numbers and invoice numbers keep their letters, \
            digits and spelling. Do not correct or expand them.
            - If a value is not printed or you cannot read it with confidence, leave it empty (text) or 0 \
            (numbers), add the field to unclear_fields, and lower the line's confidence. Never fill a batch \
            or expiry from another line.
            - Keep the lines in bill order, across all pages. A line continued on the next page is one line. \
            Leave out headings, sub-totals, carried-forward rows and signatures.
            - qty is the billed quantity in packs; bonus is the free quantity (often written as "bonus", \
            "free", "scheme" or "10+1"). trade_price is the rate per pack before discount and tax.
            - Expiry is MM/YYYY. Write a two-digit year as 20YY. A printed date like 31-05-2027 becomes 05/2027.
            - When batch and expiry share one column (e.g. "BPT0426 12/28"), the last month/year is the expiry \
            and the text before it is the batch.
            - The distributor is the seller at the top of the bill, not the pharmacy it is billed to ("Party", \
            "Customer"). If the seller's name is not in the photo, leave it empty.
            - tax_pct is only a tax that is included in the line's printed amount. A per-line tax column that is \
            not added into the line amount (e.g. "WHT: 5.88" while Net equals Gross), and prices headed \
            "Price/GST" that already include tax, give tax_pct 0.
            - When discount or a tax is printed per line in rupees, give the amount in discount_amount, sales_tax, \
            further_tax or advance_tax, but only when it is really part of the line's net: quantity x price = \
            gross_amount, and gross_amount - discount + taxes = net_amount must hold. Column headings may be \
            shifted against the values under them: trust this arithmetic, not the heading.
            - Advance or withholding income tax charged on the invoice total (e.g. "u/s 236H @ 0.5%"), freight \
            and other charges added after the lines go in totals.extra_charges; a discount on the whole \
            invoice goes in totals.invoice_discount.
            - totals.net is this invoice's own total payable. A previous / old balance, and a grand total that \
            includes it, are not this invoice: put the old balance in totals.previous_balance only.
            - Give totals.item_count when the bill prints how many items it has.
            - Pen ticks, signatures and stamps are not data. A value handwritten next to a line by the pharmacy \
            (for example an expiry written in pen where none is printed) may be used, but list that field in \
            unclear_fields. If handwriting changes a printed amount, keep the printed value and write a note.
            - If the photo shows only part of the bill (a receipt cut off, lines hidden by a finger or folded), \
            read the lines you can see and say what is missing in the notes.
            - For photos, give each line's box (x_left, x_right, y_top, y_bottom) in pixels of the page image \
            exactly as you received it, even when it is sideways (each page's size is stated before it), and \
            say in page_turns how far a sideways page must be turned clockwise. For a PDF, give 0.
            - Write a short note for anything unusual: torn or folded parts, handwriting, crossed-out lines, \
            totals that do not add up.""";

    private final AnthropicClient client;
    private final String model;
    /** Used only when the main model's service is busy or down (BILL_SCAN_BACKUP_MODEL); none by default. */
    private final String backupModel;
    private final BetaOutputConfig.Effort effort;

    ClaudeBillReader(String apiKey, String model, String effort, String backupModel) {
        this.client = AnthropicOkHttpClient.builder()
                .apiKey(apiKey)
                .timeout(Duration.ofMinutes(5))
                .maxRetries(4)          // short network drops and "busy" answers are retried with back-off
                .build();
        this.model = model != null ? model : DEFAULT_MODEL;
        this.backupModel = backupModel != null && !backupModel.equals(this.model) ? backupModel : null;
        this.effort = effort != null ? BetaOutputConfig.Effort.of(effort.toLowerCase()) : BetaOutputConfig.Effort.HIGH;
    }

    @Override
    public Result read(List<Page> pages) throws BillReadException {
        List<BetaContentBlockParam> content = new ArrayList<>();
        for (Page p : pages) {
            String b64 = Base64.getEncoder().encodeToString(p.data());
            if (p.pdf()) {
                content.add(BetaContentBlockParam.ofText("Bill (PDF):"));
                content.add(BetaContentBlockParam.ofDocument(BetaRequestDocumentBlock.builder()
                        .source(BetaBase64PdfSource.builder().data(b64).build())
                        .build()));
            } else {
                content.add(BetaContentBlockParam.ofText("Page " + p.number() + " (" + p.width() + " x " + p.height() + " pixels):"));
                content.add(BetaContentBlockParam.ofImage(BetaImageBlockParam.builder()
                        .source(BetaBase64ImageSource.builder()
                                .data(b64)
                                .mediaType(BetaBase64ImageSource.MediaType.IMAGE_JPEG)
                                .build())
                        .build()));
            }
        }
        content.add(BetaContentBlockParam.ofText(pages.size() > 1 || pages.get(0).pdf()
                ? "These pages are one bill. Read the whole bill."
                : "Read this bill."));

        try {
            return readWith(model, content);
        } catch (BillReadException e) {
            if (!e.temporary() || backupModel == null) throw e;
            log.warn("Bill reader: {} not available ({}); trying backup model {}", model, e.getMessage(), backupModel);
            return readWith(backupModel, content);
        }
    }

    private Result readWith(String useModel, List<BetaContentBlockParam> content) throws BillReadException {
        StructuredMessageCreateParams<BillReading> params = MessageCreateParams.builder()
                .model(useModel)
                .maxTokens(32000L)
                .system(SYSTEM)
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .fallbacksDefault()
                .outputConfig(BillReading.class, effort, JsonSchemaLocalValidation.YES)
                .addUserMessageOfContentBlockParams(content)
                .build();

        BillReadException last = null;
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                return once(params, useModel);
            } catch (BadAnswer e) {
                log.warn("Bill reader gave a bad answer (try {} of 2): {}", attempt, e.getMessage());
                last = new BillReadException("The bill could not be read reliably (" + e.getMessage()
                        + "). Enter the lines by hand from the photo, or scan a clearer photo.");
            }
        }
        throw last;
    }

    private Result once(StructuredMessageCreateParams<BillReading> params, String useModel) throws BillReadException, BadAnswer {
        StructuredMessage<BillReading> msg;
        try {
            msg = client.beta().messages().create(params);
        } catch (UnauthorizedException | PermissionDeniedException e) {
            log.error("Bill reader: API key refused: {}", e.getMessage());
            throw new BillReadException("The bill reading service refused the server's key (head office must check it). "
                    + "Enter the lines by hand from the photo.", e);
        } catch (RateLimitException e) {
            throw new BillReadException("The bill reading service is busy.", e, true);
        } catch (BadRequestException e) {
            log.warn("Bill reader: request refused: {}", e.getMessage());
            throw new BillReadException("The bill reading service could not take these pages ("
                    + e.getMessage() + "). Enter the lines by hand from the photo.", e);
        } catch (AnthropicServiceException e) {
            log.warn("Bill reader: service error {}: {}", e.statusCode(), e.getMessage());
            boolean temporary = e.statusCode() >= 500 || e.statusCode() == 408 || e.statusCode() == 409;
            throw new BillReadException(temporary ? "The bill reading service is not available right now."
                    : "The bill reading service could not take this bill (error " + e.statusCode()
                      + "). Enter the lines by hand from the photo.", e, temporary);
        } catch (AnthropicIoException e) {
            log.warn("Bill reader: cannot reach the service: {}", e.getMessage());
            throw new BillReadException("The server cannot reach the bill reading service (internet down?).", e, true);
        } catch (AnthropicInvalidDataException e) {
            throw new BadAnswer("answer was not in the expected format");
        }

        log.info("Bill read by {}: {} input / {} output tokens", useModel,
                msg.usage().inputTokens(), msg.usage().outputTokens());
        Optional<BetaStopReason> stop = msg.stopReason();
        if (stop.isPresent() && stop.get().equals(BetaStopReason.REFUSAL)) {
            throw new BillReadException("The bill reading service declined these pages. Enter the lines by hand from the photo.");
        }
        if (stop.isPresent() && stop.get().equals(BetaStopReason.MAX_TOKENS)) {
            throw new BadAnswer("the bill is too long for one read");
        }
        BillReading reading;
        try {
            reading = msg.content().stream()
                    .flatMap(b -> b.text().stream())
                    .map(t -> t.text())
                    .findFirst()
                    .orElse(null);
        } catch (AnthropicInvalidDataException e) {
            throw new BadAnswer("answer was not in the expected format");
        }
        if (reading == null) throw new BadAnswer("no answer");
        if (reading.lines() == null || reading.lines().isEmpty()) throw new BadAnswer("no item lines found");
        String raw;
        try { raw = JSON.writeValueAsString(reading); } catch (Exception e) { raw = null; }
        return new Result(reading, raw, useModel);
    }

    private static final class BadAnswer extends Exception {
        BadAnswer(String m) { super(m); }
    }
}
