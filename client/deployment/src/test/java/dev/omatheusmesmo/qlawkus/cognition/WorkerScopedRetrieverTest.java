package dev.omatheusmesmo.qlawkus.cognition;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.query.Metadata;
import dev.langchain4j.rag.query.Query;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;

class WorkerScopedRetrieverTest {

    private final AtomicInteger searches = new AtomicInteger();

    @Test
    void aWorkerWithoutSharedFactsRetrievesNothing() {
        WorkerScopedRetriever retriever = new WorkerScopedRetriever(this::search, new DefaultWorkerMemoryPolicy());

        List<Content> found = retriever.retrieve(query(ConversationId.crew("0123456789abcdef", "fetch")));

        assertTrue(found.isEmpty());
        assertEquals(0, searches.get());
    }

    @Test
    void aWorkerWithSharedFactsAndTheOwnerRetrieve() {
        WorkerScopedRetriever shared = new WorkerScopedRetriever(this::search,
                (memoryId, slice) -> slice == MemorySlice.FACTS);
        WorkerScopedRetriever owner = new WorkerScopedRetriever(this::search, new DefaultWorkerMemoryPolicy());

        assertEquals(1, shared.retrieve(query(ConversationId.crew("0123456789abcdef", "fetch"))).size());
        assertEquals(1, owner.retrieve(query("telegram:42")).size());
        assertEquals(1, owner.retrieve(Query.from("no metadata")).size());
        assertEquals(3, searches.get());
    }

    private List<Content> search(Query query) {
        searches.incrementAndGet();
        return List.of(Content.from("Owner works at Acme"));
    }

    private static Query query(String memoryId) {
        return Query.from("employer", Metadata.from(UserMessage.from("employer"), memoryId, List.of()));
    }
}
