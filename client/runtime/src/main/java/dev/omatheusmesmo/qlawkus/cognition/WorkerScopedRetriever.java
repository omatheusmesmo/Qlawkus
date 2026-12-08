package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;

import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;

/**
 * Active Memory for every conversation the policy lets see the owner's facts, and nothing for a crew worker
 * the facts were not shared with. Workers do not run through {@code AgentService} today, so this keeps a
 * future path from bringing the owner's facts back into a worker by the side door.
 */
final class WorkerScopedRetriever implements ContentRetriever {

    private final ContentRetriever delegate;
    private final WorkerMemoryPolicy policy;

    WorkerScopedRetriever(ContentRetriever delegate, WorkerMemoryPolicy policy) {
        this.delegate = delegate;
        this.policy = policy;
    }

    @Override
    public List<Content> retrieve(Query query) {
        Object memoryId = query.metadata() == null ? null : query.metadata().chatMemoryId();
        if (memoryId != null && !policy.allows(memoryId.toString(), MemorySlice.FACTS)) {
            return List.of();
        }
        return delegate.retrieve(query);
    }
}
