package com.medstore.scan;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Gemini / OpenAI-compatible readers: the answer format they are given, and reading their answers back. */
class BillJsonTest {

    @Test void schemaListsEveryFieldWithItsType() throws Exception {
        JsonNode s = BillJson.JSON.readTree(BillJson.schema());
        assertEquals("object", s.get("type").asText());
        JsonNode line = s.at("/properties/lines/items/properties");
        assertEquals("string", line.at("/batch/type").asText());
        assertEquals("number", line.at("/qty/type").asText());
        assertEquals("integer", line.at("/page/type").asText());
        assertEquals("array", line.at("/unclear_fields/type").asText());
        assertTrue(line.at("/expiry/description").asText().contains("MM/YYYY"));
        assertTrue(BillJson.instructions().startsWith(ClaudeBillReader.SYSTEM));
    }

    @Test void answerIsReadEvenWithCodeFencesAndMissingFields() throws Exception {
        String answer = "```json\n{\"invoice_no\":\"INV-77\",\"lines\":[{\"name_on_bill\":\"PANADOL 500MG\","
                + "\"batch\":\"B12\",\"expiry\":\"05/2027\",\"qty\":10,\"trade_price\":120.5,\"extra\":\"ignored\"}],"
                + "\"totals\":{\"net\":1205}}\n```";
        BillReading r = BillJson.parse(answer);
        assertEquals("INV-77", r.invoiceNo());
        assertEquals(1, r.lines().size());
        assertEquals("B12", r.lines().get(0).batch());
        assertEquals(10.0, r.lines().get(0).qty());
        assertEquals(0.0, r.lines().get(0).bonus(), "missing number is 0");
        assertEquals(1205.0, r.totals().net());
    }

    @Test void notJsonIsRefused() {
        assertThrows(java.io.IOException.class, () -> BillJson.parse("Sorry, I cannot read this."));
    }

    @Test void openAiAddressIsTidied() {
        assertEquals("https://openrouter.ai/api/v1", OpenAiBillReader.base("https://openrouter.ai/api/v1/"));
        assertEquals("https://api.groq.com/openai/v1", OpenAiBillReader.base("https://api.groq.com/openai/v1/chat/completions"));
        assertEquals(OpenAiBillReader.DEFAULT_BASE, OpenAiBillReader.base(" "));
    }
}
