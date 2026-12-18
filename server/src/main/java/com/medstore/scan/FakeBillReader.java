package com.medstore.scan;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Test reader: returns the reading stored in a JSON file (BILL_READER=fake:&lt;file&gt;), so matching,
 * checks, drafts and saving can be tested without calling the reading service. If the file holds
 * {"error": "...", "temporary": true|false} the read fails with that message (service-down tests).
 */
final class FakeBillReader implements BillReader {

    private static final ObjectMapper JSON = new ObjectMapper();
    private final Path file;

    FakeBillReader(Path file) { this.file = file; }

    @Override
    public Result read(List<Page> pages) throws BillReadException {
        try {
            String raw = Files.readString(file);
            var tree = JSON.readTree(raw);
            if (tree.has("error")) {
                throw new BillReadException(tree.get("error").asText(), null,
                        tree.has("temporary") && tree.get("temporary").asBoolean());
            }
            return new Result(JSON.treeToValue(tree, BillReading.class), raw, "fake");
        } catch (BillReadException e) {
            throw e;
        } catch (Exception e) {
            throw new BillReadException("Test reader: cannot read " + file + ": " + e.getMessage(), e);
        }
    }
}
