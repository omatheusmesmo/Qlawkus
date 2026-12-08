package dev.omatheusmesmo.qlawkus.cognition;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkus.logging.Log;

/**
 * The one place a conversation is reset, by the idle time-to-live or on request.
 *
 * <p>
 * Every entry point that starts new work in a conversation calls {@link #beforeTurn}: a message on any
 * channel, the REST call and stream, a routine, a scheduled task. A background run therefore starts fresh
 * after a long silence instead of answering on top of it, and cannot keep the time-to-live from firing.
 * A turn that continues work already asked for (an approval being resumed, an OAuth retry) does not.
 *
 * <p>
 * A clear asked for during a turn ({@link #requestClear}, the {@code clearContext} tool) is keyed by
 * conversation, not by request, because a streamed turn runs its tools on another thread. It takes effect in
 * {@link #afterTurn}, which every turn path calls when the turn ends, failed or not.
 *
 * <p>
 * The {@code /reset} command ({@link #isResetCommand}) clears without the model: every chat entry point
 * answers it with {@link #clear} before a turn starts, so clearing never depends on the model choosing the tool.
 *
 * <p>
 * A reset archives the conversation ({@link WorkingMemoryStore#archiveMessages}) instead of deleting it,
 * so the nightly journal still reads that part of the day. Unattended conversations (crew workers, the
 * heartbeat) empty their own memory around each run and are never touched here.
 */
@ApplicationScoped
public class ConversationLifecycle {

    static final String RESET_COMMAND = "/reset";

    /** What {@link #clear} did, with the reply every channel shows the owner. */
    public enum ClearOutcome {
        CLEARED("Context cleared. The conversation starts fresh from your next message."),
        AFTER_TURN("Context will be cleared as soon as the current reply finishes."),
        UNATTENDED("This conversation manages its own context, so there is nothing to clear.");

        private final String reply;

        ClearOutcome(String reply) {
            this.reply = reply;
        }

        public String reply() {
            return reply;
        }
    }

    private final AgentConfig config;
    private final WorkingMemoryStore store;
    private final Set<String> clearRequests = ConcurrentHashMap.newKeySet();

    @Inject
    public ConversationLifecycle(AgentConfig config, WorkingMemoryStore store) {
        this.config = config;
        this.store = store;
    }

    /** Archives {@code memoryId} when it has been idle for the configured time-to-live. */
    public void beforeTurn(String memoryId) {
        long ttlMinutes = config.contextTtlMinutes();
        if (ttlMinutes <= 0 || ConversationId.isUnattended(memoryId)) {
            return;
        }
        Instant last = store.lastActivity(memoryId);
        if (last != null && Duration.between(last, Instant.now()).toMinutes() >= ttlMinutes) {
            store.archiveMessages(memoryId);
            Log.infof("ConversationLifecycle: conversation id=%s idle >= %d min, context reset", memoryId, ttlMinutes);
        }
    }

    /** Marks {@code memoryId} to be cleared when its current turn ends. */
    public void requestClear(String memoryId) {
        clearRequests.add(memoryId);
    }

    /** Clears {@code memoryId} when a clear was requested during the turn that just ended. */
    public void afterTurn(String memoryId) {
        if (clearRequests.remove(memoryId)) {
            store.archiveMessages(memoryId);
            Log.infof("ConversationLifecycle: conversation id=%s cleared on request", memoryId);
        }
    }

    /**
     * Clears {@code memoryId} now, or when its running turn ends: archiving under a turn would leave the memory
     * with only the rest of that turn, a tool result without the call that asked for it.
     */
    public ClearOutcome clear(String memoryId) {
        if (ConversationId.isUnattended(memoryId)) {
            return ClearOutcome.UNATTENDED;
        }
        if (AgentTurn.forConversation(memoryId).isPresent()) {
            requestClear(memoryId);
            if (AgentTurn.forConversation(memoryId).isPresent() || !clearRequests.remove(memoryId)) {
                return ClearOutcome.AFTER_TURN;
            }
        }
        store.archiveMessages(memoryId);
        Log.infof("ConversationLifecycle: conversation id=%s cleared by /reset", memoryId);
        return ClearOutcome.CLEARED;
    }

    /** Whether {@code text} is the {@code /reset} command, alone, in any case, with or without a bot suffix. */
    public static boolean isResetCommand(String text) {
        if (text == null) {
            return false;
        }
        String command = text.strip().toLowerCase(Locale.ROOT);
        int at = command.indexOf('@');
        if (at >= 0 && command.indexOf(' ') < 0) {
            command = command.substring(0, at);
        }
        return command.equals(RESET_COMMAND);
    }
}
