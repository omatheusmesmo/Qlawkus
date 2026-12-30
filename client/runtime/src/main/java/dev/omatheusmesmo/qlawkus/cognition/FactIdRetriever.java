package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;
import java.util.Optional;

import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import dev.omatheusmesmo.qlawkus.dto.FactPage;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import dev.omatheusmesmo.qlawkus.store.FactChunker;
import dev.omatheusmesmo.qlawkus.store.FactQuery;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import io.quarkus.logging.Log;

/**
 * Says on each recalled segment which fact it belongs to. It sees the text before {@link OutsideMemoryRetriever} frames
 * it, because the id of a fact follows from its text.
 */
final class FactIdRetriever implements ContentRetriever {

    private final ContentRetriever delegate;
    private final FactStore facts;

    FactIdRetriever(ContentRetriever delegate, FactStore facts) {
        this.delegate = delegate;
        this.facts = facts;
    }

    @Override
    public List<Content> retrieve(Query query) {
        return delegate.retrieve(query).stream().map(this::withId).toList();
    }

    private Content withId(Content found) {
        TextSegment segment = found.textSegment();
        return FactChunker.factIdOf(segment).or(() -> lookUp(segment.text())).map(id -> {
            Metadata metadata = segment.metadata().copy().put(RecalledFacts.FACT_ID, id);
            return Content.from(TextSegment.from(segment.text(), metadata), found.metadata());
        }).orElse(found);
    }

    /** Up to 0.11.2 a later part of a long fact did not say which one it was from. No id is better than a wrong one. */
    private Optional<String> lookUp(String part) {
        try {
            FactPage holding = facts
                    .list(new FactQuery(0, 1, part.substring(0, Math.min(part.length(), FactQuery.MAX_TEXT)), null));
            return holding.total() == 1 ? Optional.of(holding.facts().getFirst().id()) : Optional.empty();
        } catch (RuntimeException failure) {
            Log.debugf("Could not tell which fact a recalled part is from (%s)", Problems.describe(failure));
            return Optional.empty();
        }
    }
}
