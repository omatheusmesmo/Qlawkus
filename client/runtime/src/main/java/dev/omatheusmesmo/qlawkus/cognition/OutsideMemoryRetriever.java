package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;

import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import dev.omatheusmesmo.qlawkus.guard.UntrustedFrame;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;

/**
 * Frames a recalled memory that was learned from outside content as data. The frame also tells the guards that the turn
 * has read such content, so a page cannot leave an instruction in memory for a later turn to follow without asking.
 */
final class OutsideMemoryRetriever implements ContentRetriever {

    private final ContentRetriever delegate;

    OutsideMemoryRetriever(ContentRetriever delegate) {
        this.delegate = delegate;
    }

    @Override
    public List<Content> retrieve(Query query) {
        return delegate.retrieve(query).stream()
                .map(found -> isOutside(found.textSegment())
                        ? Content.from(TextSegment.from(textOf(found.textSegment()), found.textSegment().metadata()),
                                found.metadata())
                        : found)
                .toList();
    }

    /** What the model is shown of a memory. */
    static String textOf(TextSegment memory) {
        return isOutside(memory)
                ? UntrustedFrame.render("memory", String.valueOf(memory.metadata().getString("source")), null, memory.text(),
                        UntrustedFrame.MAX_CHARS)
                : memory.text();
    }

    private static boolean isOutside(TextSegment memory) {
        return FactOrigin.EXTERNAL.value().equals(memory.metadata().getString(FactOrigin.KEY));
    }
}
