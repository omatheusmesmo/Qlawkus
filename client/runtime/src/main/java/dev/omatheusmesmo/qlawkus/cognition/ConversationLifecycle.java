package dev.omatheusmesmo.qlawkus.cognition;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;
import dev.omatheusmesmo.qlawkus.session.SessionLifecycle;
import dev.omatheusmesmo.qlawkus.session.SessionMailbox;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import io.quarkus.logging.Log;

/**
 * The one place a conversation is reset, by the idle time-to-live or on request.
 *
 * <p>
 * Every entry point where the owner starts a turn calls {@link #beginTurn}: a message on any channel, the
 * REST call and stream. What an idle conversation then does is {@link SessionLifecycle}'s: a persistent session
 * is suspended with a summary and resumed, an ephemeral one is archived. A routine or a scheduled task calls
 * {@link #beforeBackgroundTurn}, which resets only an ephemeral conversation, so a background run neither wakes
 * a persistent session nor keeps it from going idle. A turn that continues work already asked for (an approval
 * being resumed, an OAuth retry) calls neither.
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
 * A reset ({@code /reset}, {@code clearContext}) archives the conversation ({@link WorkingMemoryStore#archiveMessages}) instead
 * of deleting it,
 * so the nightly journal still reads that part of the day. Unattended conversations (crew workers, the
 * heartbeat) empty their own memory around each run and are never touched here.
 */
@ApplicationScoped
public class ConversationLifecycle {

    static final String RESET_COMMAND = "/reset";

    /** What {@link #clear} did, with the reply every channel shows the owner. */
    public enum ClearOutcome {
        CLEARED("Context cleared. The conversation starts fresh from your next message."),
        CLEARED_KEEPING_TASK_STATE("Context cleared. The conversation starts fresh from your next message. "
                + "The items this task created and its latest checkpoint are kept; should they be cleared too?"),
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

    private final WorkingMemoryStore store;
    private final SessionLifecycle sessions;
    private final TaskLedgers ledgers;
    private final SessionMailbox mailbox;
    private final PermissionService permissions;
    private final Set<String> clearRequests = ConcurrentHashMap.newKeySet();

    @Inject
    public ConversationLifecycle(WorkingMemoryStore store, SessionLifecycle sessions, TaskLedgers ledgers,
            SessionMailbox mailbox, PermissionService permissions) {
        this.store = store;
        this.sessions = sessions;
        this.ledgers = ledgers;
        this.mailbox = mailbox;
        this.permissions = permissions;
    }

    /**
     * Starts an owner turn in {@code memoryId}, suspending and resuming or resetting it when it was idle.
     *
     * @return the one line a channel shows the owner about what changed, empty when nothing did
     */
    public Optional<String> beginTurn(String memoryId) {
        String announcement = sessions.beginTurn(memoryId).announcement();
        mailbox.ownerTurnStarts(memoryId);
        return Optional.ofNullable(announcement);
    }

    /** {@link #beginTurn} for a caller with no channel to tell. */
    public void beforeTurn(String memoryId) {
        beginTurn(memoryId);
    }

    /** Starts a routine or a scheduled task in {@code memoryId}: resets an idle ephemeral conversation only. */
    public void beforeBackgroundTurn(String memoryId) {
        sessions.beginBackgroundTurn(memoryId);
    }

    /** Marks {@code memoryId} to be cleared when its current turn ends. */
    public void requestClear(String memoryId) {
        clearRequests.add(memoryId);
    }

    /** Clears {@code memoryId} when a clear was requested during the turn that just ended. */
    public void afterTurn(String memoryId) {
        if (clearRequests.remove(memoryId)) {
            store.archiveMessages(memoryId);
            sessions.forgetSummary(memoryId);
            ledgers.reset(memoryId);
            permissions.endConversation(memoryId);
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
        sessions.forgetSummary(memoryId);
        ledgers.reset(memoryId);
        permissions.endConversation(memoryId);
        Log.infof("ConversationLifecycle: conversation id=%s cleared by /reset", memoryId);
        return ledgers.keepsTaskState(memoryId) ? ClearOutcome.CLEARED_KEEPING_TASK_STATE : ClearOutcome.CLEARED;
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
