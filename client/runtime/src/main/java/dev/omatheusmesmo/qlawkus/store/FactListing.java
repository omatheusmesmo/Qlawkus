package dev.omatheusmesmo.qlawkus.store;

import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import dev.omatheusmesmo.qlawkus.dto.FactPage;
import dev.omatheusmesmo.qlawkus.dto.FactView;

/**
 * Filters, orders and pages facts in one place, so every store answers a {@link FactQuery} alike. A database would
 * compare case and accents by its own locale.
 */
public final class FactListing {

    /** When a file was written, which for a fact copied from the database is later than {@link FactStore#STORED_AT}. */
    public static final String CREATED_AT = "createdAt";

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Comparator<FactView> NEWEST_FIRST = Comparator
            .comparing(FactView::savedAt, Comparator.nullsLast(Comparator.reverseOrder()))
            .thenComparing(FactView::id);

    private FactListing() {
    }

    public static FactView view(String text, Map<String, String> metadata) {
        Instant stored = instant(metadata.get(FactStore.STORED_AT));
        return new FactView(FactChunker.factId(text), text, metadata.get("source"), metadata.get(FactOrigin.KEY),
                stored != null ? stored : instant(metadata.get(CREATED_AT)),
                FactExpiry.validUntil(metadata).orElse(null));
    }

    /** The page the query asks for. A text that is stored twice is one fact. */
    public static FactPage page(Stream<FactView> stored, FactQuery query) {
        String wanted = query.text() == null ? "" : plain(query.text());
        List<FactView> matching = all(stored
                .filter(fact -> fromSource(fact, query.source()) && plain(fact.text()).contains(wanted)));
        List<FactView> page = matching.stream().skip((long) query.page() * query.size()).limit(query.size()).toList();
        return new FactPage(page, query.page(), query.size(), matching.size());
    }

    /** The facts newest first, each one once. */
    private static List<FactView> all(Stream<FactView> facts) {
        Set<String> seen = new HashSet<>();
        return facts.sorted(NEWEST_FIRST).filter(fact -> seen.add(fact.id())).toList();
    }

    /** Every fact but the transcripts, newest first. */
    public static List<FactView> withoutTranscripts(Stream<FactView> stored) {
        return all(stored.filter(fact -> fromSource(fact, null)));
    }

    private static boolean fromSource(FactView fact, String source) {
        return source == null ? !MemorySource.TRANSCRIPT.value().equals(fact.source()) : source.equals(fact.source());
    }

    /** The text without case and accents, to compare two of them. */
    public static String plain(String text) {
        return MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFKD)).replaceAll("").toLowerCase(Locale.ROOT);
    }

    /** The instant a saved date says, or {@code null} when there is none that can be read. */
    public static Instant instant(String text) {
        try {
            return text == null ? null : Instant.parse(text);
        } catch (DateTimeException unreadable) {
            return null;
        }
    }
}
