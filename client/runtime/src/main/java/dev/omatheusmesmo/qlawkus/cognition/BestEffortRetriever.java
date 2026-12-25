package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;

import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import dev.omatheusmesmo.qlawkus.logging.Problems;
import io.quarkus.logging.Log;

/**
 * Lets the turn go on when the memory lookup fails. The lookup runs before every reply and calls the embedding
 * model, so without this an embedding outage leaves the agent mute while its chat model still answers. The failure
 * is logged without the query, which is the owner's message.
 */
final class BestEffortRetriever implements ContentRetriever {

    private final ContentRetriever delegate;

    BestEffortRetriever(ContentRetriever delegate) {
        this.delegate = delegate;
    }

    @Override
    public List<Content> retrieve(Query query) {
        try {
            return delegate.retrieve(query);
        } catch (RuntimeException failure) {
            Log.warnf("Active memory skipped: the lookup failed (%s), this reply goes out without recalled facts",
                    Problems.describe(failure));
            return List.of();
        }
    }
}
