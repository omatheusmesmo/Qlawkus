package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;

import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Query;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ProgramMessage;

/**
 * Looks memories up only for what the owner asked, now or in a task scheduled earlier. The heartbeat, a routine and the
 * report of a decision start a turn with a text of the program, which would cost an embedding to find facts that have
 * nothing to do with it.
 */
final class QuestionRetriever implements ContentRetriever {

    private final ContentRetriever delegate;

    QuestionRetriever(ContentRetriever delegate) {
        this.delegate = delegate;
    }

    @Override
    public List<Content> retrieve(Query query) {
        return isOfTheOwner(query) ? delegate.retrieve(query) : List.of();
    }

    private static boolean isOfTheOwner(Query query) {
        boolean heartbeat = query.metadata() != null && ConversationId.HEARTBEAT.equals(query.metadata().chatMemoryId());
        return !heartbeat && ProgramMessage.of(query.text()).filter(kind -> kind != ProgramMessage.SCHEDULED_TASK).isEmpty();
    }
}
