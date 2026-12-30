package dev.omatheusmesmo.qlawkus.cognition;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ProgramMessage;
import dev.omatheusmesmo.qlawkus.skill.SkillUses;
import dev.omatheusmesmo.qlawkus.store.MessagesAppendedEvent;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkus.logging.Log;

/**
 * Bridges the store-level {@link MessagesAppendedEvent} (fired on every channel) to the
 * turn-level {@link ChatCompletedEvent}, so post-turn consumers (semantic extraction, brag
 * achievements) run regardless of entry point - REST, Discord or Telegram. Replaces the
 * previous REST-only emission that depended on the SSE stream completing.
 *
 * <p>
 * A turn is considered complete when a final assistant message is appended. Intermediate
 * assistant messages that carry tool-execution requests are skipped, so the event fires once
 * per user turn rather than once per tool round.
 */
@ApplicationScoped
public class ChatCompletionEmitter {

    private final WorkingMemoryStore workingMemoryStore;
    private final Event<ChatCompletedEvent> chatCompleted;
    private final SkillUses skillUses;

    @Inject
    public ChatCompletionEmitter(WorkingMemoryStore workingMemoryStore, Event<ChatCompletedEvent> chatCompleted,
            SkillUses skillUses) {
        this.workingMemoryStore = workingMemoryStore;
        this.chatCompleted = chatCompleted;
        this.skillUses = skillUses;
    }

    /**
     * Nobody asked for the turn of a scheduled task or a routine, so it is not read for facts, skills or achievements. A
     * skill it followed was used all the same.
     */
    void onMessagesAppended(@ObservesAsync MessagesAppendedEvent event) {
        if (!event.completesTurn() || !isTurnComplete(event.messages())) {
            return;
        }
        List<ChatMessage> window = workingMemoryStore.getMessages(event.memoryId());
        skillUses.recordFollowed(LatestTurn.messages(window));
        if (window.isEmpty() || !tracks(event.memoryId())
                || LatestTurn.startedByProgram(window).filter(ProgramMessage::recurring).isPresent()) {
            return;
        }
        Log.infof("Firing ChatCompletedEvent with %d messages from memoryId=%s",
                window.size(), event.memoryId());
        chatCompleted.fireAsync(new ChatCompletedEvent(window));
    }

    /** Heartbeat turns and crew workers run unattended, so nothing is learned from them. */
    static boolean tracks(String memoryId) {
        return !ConversationId.HEARTBEAT.equals(memoryId) && !ConversationId.isCrew(memoryId);
    }

    static boolean isTurnComplete(List<ChatMessage> appended) {
        return appended.stream().anyMatch(message -> message instanceof AiMessage ai && !ai.hasToolExecutionRequests());
    }
}
