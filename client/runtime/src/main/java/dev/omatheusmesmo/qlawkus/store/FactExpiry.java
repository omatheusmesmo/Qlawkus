package dev.omatheusmesmo.qlawkus.store;

import java.time.DateTimeException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;

/**
 * The {@code valid_until} metadata of a fact that can go stale. It is kept as epoch milliseconds, never as
 * ISO text, so a database can compare it as a number and a fact written before this key existed simply has none.
 * A missing or unreadable value means the fact does not expire.
 */
public final class FactExpiry {

    public static final String KEY = "valid_until";

    private FactExpiry() {
    }

    public static String stamp(Instant instant) {
        return Long.toString(instant.toEpochMilli());
    }

    public static Optional<Instant> validUntil(Map<String, String> metadata) {
        return parse(metadata.get(KEY));
    }

    /** Whether a retrieved segment has expired; a segment with no readable value never has. */
    public static boolean expired(TextSegment segment, Instant now) {
        return parse(segment.metadata().getString(KEY)).map(until -> !until.isAfter(now)).orElse(false);
    }

    /** The matches that are still valid at {@code now}. */
    public static List<EmbeddingMatch<TextSegment>> dropExpired(List<EmbeddingMatch<TextSegment>> matches, Instant now) {
        return matches.stream().filter(match -> !expired(match.embedded(), now)).toList();
    }

    private static Optional<Instant> parse(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.ofEpochMilli(Long.parseLong(value.strip())));
        } catch (NumberFormatException | DateTimeException e) {
            return Optional.empty();
        }
    }

    public static boolean expired(Map<String, String> metadata, Instant now) {
        return validUntil(metadata).map(until -> !until.isAfter(now)).orElse(false);
    }
}
