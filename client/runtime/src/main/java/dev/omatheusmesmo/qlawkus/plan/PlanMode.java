package dev.omatheusmesmo.qlawkus.plan;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.store.AtomicFiles;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Per-conversation plan mode: keeps the on/off switch in one small state file so a restart never loosens a
 * conversation back to immediate execution, and holds recorded calls in memory only so a restart runs nothing.
 *
 * <p>
 * Unattended turns (scheduled tasks, routines, heartbeat, crew workers) are never intercepted even when they
 * share the owner's main conversation id.
 */
@ApplicationScoped
public class PlanMode {

    static final String FILE_NAME = "plan-mode.json";

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ThreadLocal<Boolean> RUNNING_PLAN = ThreadLocal.withInitial(() -> Boolean.FALSE);

    public sealed interface TakeResult {

        record Found(PendingPlan plan) implements TakeResult {
        }

        record Expired() implements TakeResult {
        }

        /** The plan is not the one the owner saw, so it is still waiting. */
        record Changed() implements TakeResult {
        }

        record None() implements TakeResult {
        }
    }

    public enum DiscardResult {
        DISCARDED,
        EXPIRED,
        NONE
    }

    public interface Scope extends AutoCloseable {

        @Override
        void close();
    }

    private final Path file;
    private final Duration expiry;
    private final int maxSteps;
    private final Clock clock;
    private final PermissionPolicy permissions;
    private final AgentDeliveryContext delivery;
    private final WorkingMemoryStore memory;
    private final Consumer<WorkflowResultReadyEvent> results;
    private final UnaryOperator<String> redactor;
    private final Iterable<ApprovalSummary> summaries;
    private final Set<String> enabled = ConcurrentHashMap.newKeySet();
    private final Map<String, PendingPlan> plans = new ConcurrentHashMap<>();
    private final Map<String, String> shown = new ConcurrentHashMap<>();
    private final Map<String, ToolExecutor> serviceExecutors = new ConcurrentHashMap<>();
    private final Map<AgentTurn, Boolean> registeredTurns = new IdentityHashMap<>();

    @Inject
    public PlanMode(AgentConfig config, PermissionPolicy permissions, AgentDeliveryContext delivery,
            WorkingMemoryStore memory, Event<WorkflowResultReadyEvent> results, SecretRedactor redactor,
            @Any Instance<ApprovalSummary> summaries) {
        this(Path.of(config.state().root(), FILE_NAME), config.plan().expiry(), config.plan().maxSteps(),
                Clock.systemUTC(), permissions, delivery, memory, results::fireAsync, redactor::redact, summaries);
    }

    public PlanMode(Path file, Duration expiry, int maxSteps, Clock clock, PermissionPolicy permissions,
            AgentDeliveryContext delivery, WorkingMemoryStore memory, Consumer<WorkflowResultReadyEvent> results,
            UnaryOperator<String> redactor, Iterable<ApprovalSummary> summaries) {
        this.file = file;
        this.expiry = expiry;
        this.maxSteps = maxSteps;
        this.clock = clock;
        this.permissions = permissions;
        this.delivery = delivery;
        this.memory = memory;
        this.results = results;
        this.redactor = redactor;
        this.summaries = summaries;
        load();
    }

    /** Marks the current thread as executing an approved plan so tools proceed to the normal guarded chain. */
    public static Scope runningPlan() {
        Boolean previous = RUNNING_PLAN.get();
        RUNNING_PLAN.set(Boolean.TRUE);
        return () -> {
            if (Boolean.TRUE.equals(previous)) {
                RUNNING_PLAN.set(Boolean.TRUE);
            } else {
                RUNNING_PLAN.remove();
            }
        };
    }

    public static boolean isRunningPlan() {
        return Boolean.TRUE.equals(RUNNING_PLAN.get());
    }

    public boolean isEnabled(String conversation) {
        return conversation != null && !conversation.isBlank() && enabled.contains(conversation);
    }

    /**
     * Whether plan mode intercepts calls right now. Unattended turns are excluded because scheduled tasks and
     * routines run inside the owner's main conversation id.
     */
    public boolean isActive(String conversation) {
        return isEnabled(conversation) && !delivery.unattended() && !ConversationId.isUnattended(conversation);
    }

    /** Turns plan mode on immediately in memory and reports whether the switch was persisted. */
    public boolean enable(String conversation) {
        if (conversation == null || conversation.isBlank()) {
            return false;
        }
        synchronized (this) {
            enabled.add(conversation);
            return save();
        }
    }

    /**
     * Turns plan mode off only when the change persists, so a restart cannot silently turn it back on after
     * telling the owner it was off.
     */
    public boolean disable(String conversation) {
        if (conversation == null || conversation.isBlank()) {
            return false;
        }
        synchronized (this) {
            if (!enabled.contains(conversation)) {
                return true;
            }
            Set<String> candidate = new TreeSet<>(enabled);
            candidate.remove(conversation);
            if (!save(candidate)) {
                return false;
            }
            enabled.remove(conversation);
            return true;
        }
    }

    public boolean isServiceTool(String toolName) {
        return permissions.matrix().registry().entry(toolName).filter(entry -> !entry.gated()).isPresent();
    }

    public boolean isGatedTool(String toolName) {
        return permissions.matrix().registry().entry(toolName).map(ToolAccessEntry::gated).orElse(true);
    }

    public void rememberServiceExecutor(String toolName, ToolExecutor executor) {
        if (toolName != null && executor != null) {
            serviceExecutors.putIfAbsent(toolName, executor);
        }
    }

    public Optional<ToolExecutor> serviceExecutor(String toolName) {
        return toolName == null ? Optional.empty() : Optional.ofNullable(serviceExecutors.get(toolName));
    }

    /**
     * True when the call must be recorded instead of executed. Unknown and unclassified tools resolve to
     * {@link AccessClass#EXECUTE} and are therefore recorded.
     */
    public boolean shouldRecord(String toolName, Object memoryId) {
        if (isRunningPlan() || toolName == null || memoryId == null) {
            return false;
        }
        String conversation = memoryId.toString();
        if (!isActive(conversation)) {
            return false;
        }
        return permissions.resolve(toolName).accessClass() != AccessClass.READ;
    }

    /** Records a non-read tool call in memory and returns the short notice handed back to the model. */
    public String record(Object memoryId, String toolName, String arguments) {
        String conversation = memoryId.toString();
        String rawArgs = arguments == null ? "{}" : arguments;
        Instant now = clock.instant();
        String summary = PlanText.summarize(toolName, rawArgs, summaries, redactor);
        boolean[] limited = new boolean[1];
        int[] stepNumber = new int[1];
        plans.compute(conversation, (ignored, existing) -> {
            PendingPlan base = existing == null || existing.isExpired(now)
                    ? new PendingPlan(List.of(), now, now.plus(expiry))
                    : existing;
            if (base.steps().size() >= maxSteps) {
                limited[0] = true;
                return base;
            }
            List<PlanStep> next = new ArrayList<>(base.steps());
            boolean mayDiffer = PlanText.mayDependOnEarlier(rawArgs, base.steps());
            PlanStep step = new PlanStep(next.size() + 1, toolName, rawArgs, summary, mayDiffer);
            next.add(step);
            stepNumber[0] = step.number();
            return new PendingPlan(next, base.createdAt(), base.expiresAt());
        });
        registerTurnDelivery(conversation, delivery.snapshot());
        if (limited[0]) {
            return "Not run: plan mode is on, and the plan already has the maximum of " + maxSteps
                    + " steps. Stop recording more changing calls and present the plan so the owner can approve "
                    + "or discard it.";
        }
        return "Not run: plan mode is on. Recorded as step " + stepNumber[0] + " (" + toolName
                + ") in the pending plan. Continue planning; the owner will review and approve or discard the plan "
                + "once you finish. Do not claim this action already happened.";
    }

    public Optional<PendingPlan> pending(String conversation) {
        if (conversation == null || conversation.isBlank()) {
            return Optional.empty();
        }
        PendingPlan plan = plans.get(conversation);
        if (plan == null) {
            return Optional.empty();
        }
        if (plan.isExpired(clock.instant())) {
            return Optional.empty();
        }
        return Optional.of(plan);
    }

    public boolean hasExpiredPlan(String conversation) {
        if (conversation == null || conversation.isBlank()) {
            return false;
        }
        PendingPlan plan = plans.get(conversation);
        return plan != null && plan.isExpired(clock.instant());
    }

    /**
     * Removes and returns the pending plan atomically, so it can never be approved twice, and only when it is still the
     * one the owner saw: a turn can add steps between the moment the plan is shown and the approval.
     */
    public TakeResult takeForRun(String conversation, String seenVersion) {
        if (conversation == null || conversation.isBlank()) {
            return new TakeResult.None();
        }
        PendingPlan waiting = plans.get(conversation);
        if (waiting == null) {
            return new TakeResult.None();
        }
        if (waiting.isExpired(clock.instant())) {
            plans.remove(conversation, waiting);
            return new TakeResult.Expired();
        }
        if (!waiting.version().equals(seenVersion) || !plans.remove(conversation, waiting)) {
            return new TakeResult.Changed();
        }
        shown.remove(conversation);
        return new TakeResult.Found(waiting);
    }

    /** The pending plan as the owner reads it, remembered as the one a later {@code /plan approve} is about. */
    public Optional<String> show(String conversation) {
        return pending(conversation).map(plan -> {
            shown.put(conversation, plan.version());
            return render(plan);
        });
    }

    /** The version of the plan last shown in this conversation, or an empty text. */
    public String shownVersion(String conversation) {
        return shown.getOrDefault(conversation, "");
    }

    public DiscardResult discard(String conversation) {
        if (conversation == null || conversation.isBlank()) {
            return DiscardResult.NONE;
        }
        shown.remove(conversation);
        PendingPlan removed = plans.remove(conversation);
        if (removed == null) {
            return DiscardResult.NONE;
        }
        return removed.isExpired(clock.instant()) ? DiscardResult.EXPIRED : DiscardResult.DISCARDED;
    }

    public String render(PendingPlan plan) {
        return PlanText.render(plan, clock.instant(), redactor);
    }

    private void registerTurnDelivery(String conversation, AgentDeliveryContext.Snapshot origin) {
        Optional<AgentTurn> open = AgentTurn.forConversation(conversation);
        if (open.isEmpty()) {
            return;
        }
        AgentTurn turn = open.get();
        synchronized (registeredTurns) {
            if (registeredTurns.containsKey(turn)) {
                return;
            }
            if (turn.afterClose(() -> publishPlan(conversation, turn, origin))) {
                registeredTurns.put(turn, Boolean.TRUE);
            }
        }
    }

    private void publishPlan(String conversation, AgentTurn turn, AgentDeliveryContext.Snapshot origin) {
        synchronized (registeredTurns) {
            registeredTurns.remove(turn);
        }
        Optional<String> current = show(conversation);
        if (current.isEmpty()) {
            return;
        }
        String text = current.get();
        if (memory != null) {
            memory.appendMessages(conversation, List.of(AiMessage.from(text)), false);
        }
        if (results != null && origin != null && origin.providerId() != null && origin.chatId() != null) {
            results.accept(new WorkflowResultReadyEvent(MessageOrigin.REPLY, origin.providerId(), origin.chatId(),
                    origin.threadId(), text));
        }
    }

    private void load() {
        if (file == null || Files.notExists(file)) {
            return;
        }
        try {
            JsonNode root = JSON.readTree(Files.readString(file));
            if (root == null || !root.isObject()) {
                return;
            }
            root.properties().forEach(entry -> {
                if (entry.getValue().booleanValue(false)) {
                    enabled.add(entry.getKey());
                }
            });
        } catch (IOException | RuntimeException e) {
            Log.warnf("Plan mode state at %s could not be read (%s); starting with plan mode off",
                    file, e.getClass().getSimpleName());
        }
    }

    private boolean save() {
        return save(new TreeSet<>(enabled));
    }

    private boolean save(Set<String> conversations) {
        if (file == null) {
            return true;
        }
        ObjectNode root = JSON.createObjectNode();
        conversations.forEach(conversation -> root.put(conversation, true));
        try {
            AtomicFiles.write(file, JSON.writeValueAsString(root));
            return true;
        } catch (UncheckedIOException e) {
            Log.errorf(e, "Could not save plan mode state");
            return false;
        }
    }
}
