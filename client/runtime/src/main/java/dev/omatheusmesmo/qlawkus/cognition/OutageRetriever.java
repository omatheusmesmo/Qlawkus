package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;

import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;

/**
 * Active memory while the lookup by vector fails ({@link OutageRecall}). It wraps the lookup itself, under the filter for
 * crew workers, so a worker gets none of what it returns either.
 */
final class OutageRetriever implements ContentRetriever {

    private final ContentRetriever delegate;
    private final OutageRecall outage;

    OutageRetriever(ContentRetriever delegate, OutageRecall outage) {
        this.delegate = delegate;
        this.outage = outage;
    }

    @Override
    public List<Content> retrieve(Query query) {
        try {
            return delegate.retrieve(query);
        } catch (RuntimeException failure) {
            return outage.recall(query.text(), failure).stream().map(Content::from).toList();
        }
    }
}
