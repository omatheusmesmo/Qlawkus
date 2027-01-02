package dev.omatheusmesmo.qlawkus.agent;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.jboss.logmanager.MDC;

import dev.omatheusmesmo.qlawkus.logging.FailureSummary;
import dev.omatheusmesmo.qlawkus.model.NormalizedTokenUsage;
import dev.omatheusmesmo.qlawkus.model.ServedTier;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import io.quarkus.logging.Log;

/**
 * One agent turn as the operator sees it: a single INFO line on the way out, carrying the channel,
 * the conversation, how long it took, which model tier answered, the tools it ran, the facts active
 * memory injected, the token counts when the provider reported them, and the outcome. Never the
 * message, the reply, the arguments or the results.
 *
 * <p>
 * The turn is bound to the thread that runs the model call through {@link #bind()}, which also puts
 * {@code channel}, {@code conversation} and {@code workload} into the MDC for the duration. A
 * streamed turn cannot rely on that thread for everything: the tool loop continues on the provider's
 * callback threads, so the stream seam reports tools and tiers itself and the tool decorators stay
 * out of its way. The conversation id is the lookup key for work that has no thread in common with
 * the turn, such as a tool call, which receives the memory id and nothing else.
 */
public final class AgentTurn {

    private static final String CHANNEL_KEY = "channel";
    private static final String CONVERSATION_KEY = "conversation";
    private static final String WORKLOAD_KEY = "workload";
    private static final String CHANNEL_REST = "rest";
    private static final String CHANNEL_SYSTEM = "system";
    private static final String UNKNOWN = "unknown";
    private static final ThreadLocal<AgentTurn> BOUND = new ThreadLocal<>();
    private static final Map<String, AgentTurn> OPEN = new ConcurrentHashMap<>();

    private final String id;
    private final String conversation;
    private final String channel;
    private final String workload;
    private final boolean streamed;
    private final AgentReplyStyle replyStyle;
    private final long startedAt = System.nanoTime();
    private final List<String> tools = new CopyOnWriteArrayList<>();
    private final AtomicInteger facts = new AtomicInteger();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final List<Runnable> afterClose = new ArrayList<>();
    private final Map<Object, String> toolResults = new ConcurrentHashMap<>();
    private volatile Integer inputTokens;
    private volatile Integer cachedInputTokens;
    private volatile Integer cacheWriteInputTokens;
    private volatile Integer outputTokens;
    private volatile Integer thinkingTokens;
    private volatile String tier;
    private volatile String request;

    private AgentTurn(String id, String conversation, String channel, String workload, boolean streamed,
            AgentReplyStyle replyStyle) {
        this.id = id;
        this.conversation = conversation;
        this.channel = channel;
        this.workload = workload;
        this.streamed = streamed;
        this.replyStyle = replyStyle;
    }

    /**
     * Opens a turn for {@code conversation}. Opening does not bind it to the thread; {@link #bind()}
     * does, and every turn must be closed exactly once.
     */
    public static AgentTurn open(String conversation, String channel, boolean streamed) {
        return open(conversation, channel, streamed, AgentReplyStyle.DEFAULT);
    }

    public static AgentTurn open(String conversation, String channel, boolean streamed, AgentReplyStyle replyStyle) {
        return open(TurnId.next(), conversation, channel, streamed, replyStyle);
    }

    /** Opens a turn whose id the caller already gave out. */
    static AgentTurn open(String id, String conversation, String channel, boolean streamed, AgentReplyStyle replyStyle) {
        AgentTurn turn = new AgentTurn(id, conversation, channel, WorkloadContext.current(), streamed, replyStyle);
        OPEN.put(conversation, turn);
        return turn;
    }

    /** What names this turn, see {@link TurnId}. */
    public String id() {
        return id;
    }

    /** The conversation this turn belongs to. */
    public String conversation() {
        return conversation;
    }

    /** The channel a turn arrived on: the messaging provider when one delivers it, else REST. */
    public static String channelOf(String conversation, AgentDeliveryContext delivery) {
        if (ConversationId.SYSTEM.equals(conversation)) {
            return CHANNEL_SYSTEM;
        }
        if (delivery != null && delivery.hasDeliveryInfo()) {
            return delivery.providerId();
        }
        return CHANNEL_REST;
    }

    /** The turn bound to this thread, or {@code null} when none is. */
    public static AgentTurn current() {
        return BOUND.get();
    }

    /** The open turn of {@code conversation}, which work on other threads can reach by its id. */
    public static Optional<AgentTurn> forConversation(String conversation) {
        return conversation == null ? Optional.empty() : Optional.ofNullable(OPEN.get(conversation));
    }

    /** Outcome word for a finished stream: a failure, a cancellation or a clean completion. */
    public static String outcomeOf(Throwable failure, boolean cancelled) {
        if (failure != null) {
            return "error";
        }
        return cancelled ? "cancelled" : "ok";
    }

    /**
     * Binds this turn to the current thread and the MDC. Closing the returned handle unbinds it and
     * reads the tier the last synchronous model call on this thread was served by, so a turn that
     * never streams gets its tier without a callback.
     */
    public Binding bind() {
        AgentTurn previous = BOUND.get();
        BOUND.set(this);
        ServedTier.clear();
        putMdc();
        return new Binding(previous);
    }

    public boolean streamed() {
        return streamed;
    }

    public AgentReplyStyle replyStyle() {
        return replyStyle;
    }

    /**
     * Keeps the text the turn answers, for work that starts during it and needs to quote it later, such as
     * a crew. It is never logged, and it goes when the turn closes.
     */
    public AgentTurn request(String text) {
        request = text;
        return this;
    }

    /** The text this turn answers, when the entry point recorded it. */
    public Optional<String> request() {
        return Optional.ofNullable(request);
    }

    /** Reuses the outcome of an identical tool operation within this turn. */
    public String toolResultOnce(Object operation, Supplier<String> execute) {
        return toolResults.computeIfAbsent(operation, ignored -> execute.get());
    }

    public void tool(String name) {
        tools.add(name);
    }

    /** How long this turn has been running. */
    public Duration elapsed() {
        return Duration.ofNanos(Math.max(0L, System.nanoTime() - startedAt));
    }

    /** Names of the tools recorded for this turn so far, in call order. */
    public List<String> tools() {
        return List.copyOf(tools);
    }

    public void facts(int count) {
        facts.addAndGet(count);
    }

    public void usage(Integer input, Integer output) {
        if (input != null) {
            inputTokens = input;
        }
        if (output != null) {
            outputTokens = output;
        }
    }

    /**
     * Adds what one model call of this turn used, for a turn answered in one piece: nothing sums its calls the
     * way the final event of a streamed turn does. A count the provider did not report leaves the total as it is.
     */
    public synchronized void addUsage(Integer input, Integer cached, Integer output) {
        usage(plus(inputTokens, input), plus(outputTokens, output));
        cachedInput(plus(cachedInputTokens, cached));
    }

    /** Adds normalized token counts from one blocking model call of this turn. */
    public synchronized void addUsage(NormalizedTokenUsage usage) {
        addUsage(usage.inputTokens(), usage.cachedInputTokens(), usage.outputTokens());
        cacheWriteInput(plus(cacheWriteInputTokens, usage.cacheWriteInputTokens()));
        thinking(plus(thinkingTokens, usage.thinkingTokens()));
    }

    public void cacheWriteInput(Integer written) {
        if (written != null) {
            cacheWriteInputTokens = written;
        }
    }

    public void thinking(Integer tokens) {
        if (tokens != null) {
            thinkingTokens = tokens;
        }
    }

    private static Integer plus(Integer total, Integer more) {
        if (total == null || more == null) {
            return total == null ? more : total;
        }
        return total + more;
    }

    /** Input tokens the provider served from its prompt cache, a part of the input count. */
    public void cachedInput(Integer cached) {
        if (cached != null) {
            cachedInputTokens = cached;
        }
    }

    public void tier(String servedBy) {
        if (servedBy != null) {
            tier = servedBy;
        }
    }

    /**
     * Logs the turn's one INFO line and removes it from the open turns. Idempotent, so the seam that
     * finishes a turn and a failure path can both call it.
     */
    public void close(String outcome) {
        close(outcome, null);
    }

    /**
     * Closes the turn as a failure: the line ends with {@code error} and {@code cause} from
     * {@code failure}. A {@code null} failure leaves the line as an ordinary one.
     */
    public void close(String outcome, FailureSummary failure) {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        OPEN.remove(conversation, this);
        try {
            logClosed(outcome, failure);
        } finally {
            runAfterClose();
        }
    }

    /**
     * Registers work to run once this turn has closed, in registration order, whatever the outcome. Returns
     * {@code false} without registering when the turn is already closed, so the caller does the work itself. The
     * check and the registration are one step against {@link #close(String, FailureSummary)}, so work is never
     * left behind by a turn that closes at the same moment.
     */
    public boolean afterClose(Runnable action) {
        synchronized (afterClose) {
            if (closed.get()) {
                return false;
            }
            afterClose.add(action);
            return true;
        }
    }

    private void runAfterClose() {
        List<Runnable> actions;
        synchronized (afterClose) {
            actions = List.copyOf(afterClose);
            afterClose.clear();
        }
        for (Runnable action : actions) {
            try {
                action.run();
            } catch (RuntimeException failure) {
                Log.warnf("Work registered on a closed agent turn failed (%s)", failure.getClass().getSimpleName());
            }
        }
    }

    private void logClosed(String outcome, FailureSummary failure) {
        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
        putMdc();
        try {
            Log.infof("Agent turn channel=%s conversation=%s workload=%s outcome=%s tier=%s duration=%dms "
                    + "tools=%s facts=%d tokens=%s cachedInput=%s replyLanguage=%s%s%s",
                    channel, conversation, workload, outcome, orUnknown(tier), durationMs, describeTools(),
                    facts.get(), describeTokens(), describeCachedInput(), orUnknown(replyStyle.language()),
                    describeOptionalCounts(), describeFailure(failure));
        } finally {
            clearMdc();
        }
    }

    private String describeOptionalCounts() {
        StringBuilder extra = new StringBuilder();
        if (cacheWriteInputTokens != null) {
            extra.append(" cacheWrite=").append(cacheWriteInputTokens);
        }
        if (thinkingTokens != null) {
            extra.append(" thinking=").append(thinkingTokens);
        }
        return extra.toString();
    }

    private static String describeFailure(FailureSummary failure) {
        return failure == null ? "" : " error=" + failure.error() + " cause=" + failure.cause();
    }

    private void putMdc() {
        MDC.put(CHANNEL_KEY, channel);
        MDC.put(CONVERSATION_KEY, conversation);
        MDC.put(WORKLOAD_KEY, workload);
    }

    private static void clearMdc() {
        MDC.remove(CHANNEL_KEY);
        MDC.remove(CONVERSATION_KEY);
        MDC.remove(WORKLOAD_KEY);
    }

    private String describeTools() {
        if (tools.isEmpty()) {
            return "0";
        }
        return tools.size() + " [" + String.join(",", tools) + "]";
    }

    private String describeTokens() {
        if (inputTokens == null && outputTokens == null) {
            return UNKNOWN;
        }
        return orUnknown(inputTokens) + "/" + orUnknown(outputTokens);
    }

    private String describeCachedInput() {
        Integer cached = cachedInputTokens;
        Integer input = inputTokens;
        if (cached == null || input == null) {
            return orUnknown(cached);
        }
        return cached + " (" + (input == 0 ? 0 : Math.round(100.0 * cached / input)) + "%)";
    }

    private static String orUnknown(Object value) {
        return value == null ? UNKNOWN : value.toString();
    }

    /** The thread binding of a turn. Closing it restores the previous binding and clears the MDC. */
    public final class Binding implements AutoCloseable {

        private final AgentTurn previous;

        private Binding(AgentTurn previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            if (!streamed && tier == null) {
                tier(ServedTier.lastOnThread());
            }
            if (previous == null) {
                BOUND.remove();
            } else {
                BOUND.set(previous);
            }
            clearMdc();
        }
    }
}
