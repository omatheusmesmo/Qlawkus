package dev.omatheusmesmo.qlawkus.cognition;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageType;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.store.FactOrigin;
import dev.omatheusmesmo.qlawkus.store.FactStore;
import dev.omatheusmesmo.qlawkus.store.MemorySource;
import dev.omatheusmesmo.qlawkus.store.MessagesAppendedEvent;
import io.quarkus.logging.Log;

/**
 * Archives conversation transcripts into the embedding store (tagged {@code source=transcript}) so
 * the agent can semantically search past conversations (Hermes' {@code session_search}). Distinct
 * from extracted facts: this preserves what was actually said. Hash dedup makes re-archival cheap,
 * so it is safe even though the same message may arrive in several events. What the agent answered after reading outside
 * content is marked as such; what the owner wrote is not. Each message has a date later than the one before it, and all
 * of them the same number of digits, so that they are found in the order they were said.
 */
@ApplicationScoped
public class TranscriptArchiveObserver {

    private static final DateTimeFormatter SAID_AT = new DateTimeFormatterBuilder().appendInstant(6).toFormatter();

    private final FactStore factStore;
    private final AgentConfig agentConfig;
    private final OutsideContent outside;

    @Inject
    public TranscriptArchiveObserver(FactStore factStore, AgentConfig agentConfig, OutsideContent outside) {
        this.factStore = factStore;
        this.agentConfig = agentConfig;
        this.outside = outside;
    }

    void onMessagesAppended(@ObservesAsync MessagesAppendedEvent event) {
        if (!event.completesTurn() || !agentConfig.transcriptArchive().enabled()
                || ConversationId.isCrew(event.memoryId()) || ConversationId.isTrigger(event.memoryId())) {
            return;
        }
        boolean readOutside = !event.messages().isEmpty() && !OutsideContent.isOfTheOwner(event.messages().getFirst())
                && outside.sinceTheOwnerWrote(event.memoryId()).isPresent();
        Instant saidAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        for (ChatMessage message : event.messages()) {
            readOutside = outside.broughtBy(message).isPresent()
                    || (readOutside && !OutsideContent.isOfTheOwner(message));
            if (message.type() != ChatMessageType.USER && message.type() != ChatMessageType.AI) {
                continue;
            }
            String text = ConversationFormatter.format(List.of(message)).trim();
            if (text.equals(message.type().name() + ":")) {
                continue;
            }
            saidAt = saidAt.plus(1, ChronoUnit.MICROS);
            try {
                Map<String, Object> metadata = new HashMap<>(Map.of(
                        "source", MemorySource.TRANSCRIPT.value(),
                        "memoryId", event.memoryId(),
                        FactStore.STORED_AT, SAID_AT.format(saidAt)));
                if (message instanceof AiMessage ? readOutside : OutsideMarks.isIn(text)) {
                    metadata.put(FactOrigin.KEY, FactOrigin.EXTERNAL.value());
                }
                factStore.store(text, metadata);
            } catch (Exception e) {
                Log.warnf(e, "Failed to archive transcript message");
            }
        }
    }
}
