package com.medstore.scan;

import java.util.List;

/**
 * The online reader first (it reads handwriting and odd layouts better); when it cannot be used — no
 * internet, key refused, quota used up — the words the PC's own text reader found, at once, instead of
 * making the bill wait.
 */
public final class FallbackReader implements BillReader {

    private final BillReader online;
    private final BillReader offline;

    public FallbackReader(BillReader online, BillReader offline) {
        this.online = online;
        this.offline = offline;
    }

    /** The reader to use: either one alone when the other is missing, both when there are two, null for none. */
    public static BillReader of(BillReader online, BillReader offline) {
        if (online == null) return offline;
        if (offline == null) return online;
        return new FallbackReader(online, offline);
    }

    @Override
    public Result read(List<Page> pages) throws BillReadException {
        try {
            return online.read(pages);
        } catch (BillReadException e) {
            try {
                Result r = offline.read(pages);
                BillReading b = r.reading();
                String note = "The online reader could not be used (" + e.getMessage() + "). " + (b.notes() == null ? "" : b.notes());
                return new Result(b.withNotes(note.trim()), r.rawJson(), r.readerName());
            } catch (BillReadException alsoFailed) {
                throw e;
            }
        }
    }
}
