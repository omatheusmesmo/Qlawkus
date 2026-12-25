package dev.omatheusmesmo.qlawkus.cognition;

import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;

import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import dev.omatheusmesmo.qlawkus.store.FactExpiry;

/**
 * Keeps a fact whose {@code valid_until} has passed out of Active Memory. The nightly review removes it, but until
 * it runs the fact is still in the store, and a stale statement must not be read as true in the meantime. A fact
 * with no readable expiry is always kept.
 */
final class ExpiredFactFilter implements ContentRetriever {

    private final ContentRetriever delegate;
    private final Supplier<Instant> clock;

    ExpiredFactFilter(ContentRetriever delegate) {
        this(delegate, Instant::now);
    }

    ExpiredFactFilter(ContentRetriever delegate, Supplier<Instant> clock) {
        this.delegate = delegate;
        this.clock = clock;
    }

    @Override
    public List<Content> retrieve(Query query) {
        Instant now = clock.get();
        return delegate.retrieve(query).stream()
                .filter(content -> !FactExpiry.expired(content.textSegment(), now))
                .toList();
    }
}
