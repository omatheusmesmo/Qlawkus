package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;
import java.util.stream.Stream;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;

/**
 * Active memory for the facts that the lookup by vector cannot find ({@link OutageRecall}). It wraps the lookup itself, under
 * the filter for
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
        List<Content> found;
        try {
            found = delegate.retrieve(query);
        } catch (RuntimeException failure) {
            return outage.recall(query.text(), failure).stream().map(Content::from).toList();
        }
        List<TextSegment> waiting = outage.waiting(query.text(), found.stream().map(Content::textSegment).toList());
        return waiting.isEmpty() ? found : Stream.concat(found.stream(), waiting.stream().map(Content::from)).toList();
    }
}
