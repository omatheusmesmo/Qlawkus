package dev.omatheusmesmo.qlawkus.store;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The metadata of a fact the owner corrected, made in one place so every store keeps the same. */
public final class FactCorrection {

    /** What described the earlier text: its segments, when its file was written and how long it was true. */
    private static final List<String> OF_THE_EARLIER_TEXT = List.of(FactChunker.FACT_HASH, FactChunker.CHUNK_INDEX,
            FactChunker.CHUNK_COUNT, FactChunker.FACT_TEXT, FactListing.CREATED_AT, FactExpiry.KEY);

    private FactCorrection() {
    }

    /**
     * The new text rests on the word of the owner, whoever the earlier one came from. It counts as saved now, since the
     * latest of two facts that disagree is the one that holds.
     */
    public static Map<String, String> metadata(Map<String, String> earlier, Instant now) {
        Map<String, String> corrected = new LinkedHashMap<>(earlier);
        OF_THE_EARLIER_TEXT.forEach(corrected::remove);
        corrected.put(FactOrigin.KEY, FactOrigin.OWNER.value());
        corrected.put(FactStore.STORED_AT, now.toString());
        return corrected;
    }
}
