package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageType;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import dev.omatheusmesmo.qlawkus.store.MessagesAppendedEvent;
import io.quarkus.logging.Log;

/**
 * Archives conversation transcripts into the embedding store (tagged {@code source=transcript}) so
 * the agent can semantically search past conversations (Hermes' {@code session_search}). Distinct
 * from extracted facts: this preserves what was actually said. Hash dedup makes re-archival cheap,
 * so it is safe even though the same message may arrive in several events.
 */
@ApplicationScoped
public class TranscriptArchiveObserver {

    private final FactStore factStore;
    private final AgentConfig agentConfig;

    @Inject
    public TranscriptArchiveObserver(FactStore factStore, AgentConfig agentConfig) {
        this.factStore = factStore;
        this.agentConfig = agentConfig;
    }

    void onMessagesAppended(@ObservesAsync MessagesAppendedEvent event) {
        if (!event.completesTurn() || !agentConfig.transcriptArchive().enabled()
                || ConversationId.isCrew(event.memoryId())) {
            return;
        }
        for (ChatMessage message : event.messages()) {
            if (message.type() != ChatMessageType.USER && message.type() != ChatMessageType.AI) {
                continue;
            }
            String text = ConversationFormatter.format(List.of(message)).trim();
            if (text.isBlank()) {
                continue;
            }
            try {
                factStore.store(text, Map.of(
                        "source", MemorySource.TRANSCRIPT.value(),
                        "memoryId", event.memoryId()));
            } catch (Exception e) {
                Log.warnf(e, "Failed to archive transcript message");
            }
        }
    }
}
