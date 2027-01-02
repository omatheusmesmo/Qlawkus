package dev.omatheusmesmo.qlawkus.specialists;

import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import org.jboss.logging.MDC;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityRecorder;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.Principals;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.CrewOutcomeSink;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyChanged;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyGate;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomySource;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CrewLiveCardEvent;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.cognition.MemorySlice;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.crew.CrewInteraction;
import dev.omatheusmesmo.qlawkus.crew.CrewQuestionPromptEvent;
import dev.omatheusmesmo.qlawkus.crew.CrewQuestionSettledEvent;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.logging.FailureChain;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.ModelProblems;
import dev.omatheusmesmo.qlawkus.model.ModelScope;
import dev.omatheusmesmo.qlawkus.model.ServedTier;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.model.WorkloadGuards;
import dev.omatheusmesmo.qlawkus.session.CrewSessionId;
import dev.omatheusmesmo.qlawkus.tool.ToolCallVeto;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceConfinement;
import dev.omatheusmesmo.qlawkus.tool.worktree.GitWorktrees;
import dev.omatheusmesmo.qlawkus.tool.worktree.Worktree;
import dev.omatheusmesmo.qlawkus.tool.worktree.WorktreeException;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.quarkus.logging.Log;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;

/**
 * Runs crews. At most {@code max-active} crews run at once and up to {@code max-queued} more wait in order;
 * at most {@code concurrency} worker threads are alive across all of them. A worker that timed out or was
 * cancelled keeps its slot until its thread really returns, and what it returns afterwards is discarded.
 * Every state change happens under this object's monitor and is written to the board before it can be
 * observed; notices are sent outside it.
 */
@ApplicationScoped
public class CrewService implements CrewOutcomeSink, ToolCallVeto {

    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9-]{0,31}");
    private static final int MAX_TITLE = 120;
    private static final int MAX_BRIEF = 2_000;
    private static final int MAX_REQUEST = 2_000;
    private static final int MAX_TOOLS = 30;
    static final int MAX_DEPTH = 4;
    private static final int MAX_APPROVAL_SUMMARY = 500;
    private static final int MAX_QUESTION_CHARS = 500;
    private static final int MAX_QUESTION_OPTIONS = 4;
    private static final int MAX_OPTION_CHARS = 80;
    private static final int MAX_NOTE_CHARS = 500;
    private static final int MAX_MESSAGE_REFS = 256;
    private static final String QUESTION_TIMEOUT_RETURN = "the owner did not answer; continue with your best judgement and say what you assumed";
    private static final String QUESTION_SECRET_REFUSED_RETURN = "the owner's answer was refused because it looked like a secret";
    private static final String OWNER_SECRET_REFUSED_NOTICE = "Your answer was refused because it looked like a secret; never send passwords or secrets to a worker.";
    private static final String QUESTION_STOPPED_LINE = "Worker stopped before answering.";
    private static final String CREW_TIMEOUT_ERROR = "crew duration limit reached (qlawkus.specialists.crew.max-duration)";
    private static final Pattern TOOL_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_.:-]{0,63}");
    private static final String TRUNCATED = "[truncated]";
    private static final String CREW_MDC = "crew";
    private static final List<SpecialistsConfig.Tier> DEFAULT_PERMITTED = List.of(SpecialistsConfig.Tier.DEFAULT,
            SpecialistsConfig.Tier.FALLBACK);
    private static final CrewSynthesisTurn NO_SYNTHESIS = prompt -> {
        throw new IllegalStateException("No synthesis turn is wired.");
    };
    private static final Consumer<WorkflowResultReadyEvent> NO_REPLIES = reply -> {
    };
    private static final Consumer<CrewLiveCardEvent> NO_LIVE = event -> {
    };
    private static final Consumer<CrewQuestionPromptEvent> NO_QUESTION_PROMPTS = event -> {
    };
    private static final Consumer<CrewQuestionSettledEvent> NO_QUESTION_SETTLED = event -> {
    };
    private static final String HOLDER_PREFIX = "crew ";
    private static final String WORKTREE_PROMPT = """

            Your own git worktree is %s, on the new branch %s. Work only there and not in the workspace root: give it as
            the workdir of shell tools and start every file path with it.
            """;
    static final String STOPPED = "Not run: this crew worker was cancelled or ran out of time. Stop calling tools "
            + "and end your reply now.";
    private static final String PROMPT = """
            You are a background worker in a crew, working alone on one task. Only use askOwner if you are
            genuinely blocked on an ambiguity; otherwise work from your brief. A tool call that has to wait for
            the owner's approval has NOT run: do not retry it, and say in your reply what is waiting for approval.
            Reply with your findings only.
            """;

    private String workerPromptPrefix(SpecialistDefinition role) {
        String workspaceLine = workspace == null ? ""
                : "\nWorkspace root: " + workspace
                        + ". Omit workdir in shell tools to run here rather than guessing a path.\n";
        String roleSection = role == null ? ""
                : "\nSpecialist role (" + role.id() + "):\n" + role.instructions() + "\n";
        return PROMPT + workspaceLine + roleSection + "\nTask:\n";
    }

    private final SpecialistsConfig.CrewSettings settings;
    private final CrewStore store;
    private final Path workspace;
    private final CrewWorkerTurn turn;
    private final CrewSynthesisTurn synthesis;
    private final Executor executor;
    private final Consumer<MessageCardReadyEvent> notices;
    private final Consumer<CrewLiveCardEvent> liveCards;
    private final Consumer<WorkflowResultReadyEvent> replies;
    private final Consumer<CrewQuestionPromptEvent> questionPrompts;
    private final Consumer<CrewQuestionSettledEvent> questionSettled;
    private final UnaryOperator<String> redactor;
    private final Clock clock;
    private final int concurrency;
    private final int bulkhead;
    private final ScheduledExecutorService timers;
    private final AgentMeters meters;
    private final List<SpecialistsConfig.Tier> permitted;
    private final CrewTracing tracing;
    private final CrewOriginDelivery originDelivery;
    private final ActivityLog activityLog;
    private final AutonomyGate autonomy;
    private final GitWorktrees worktrees;
    private final SpecialistCatalog catalog;
    private final ToolAccessRegistry toolAccess;
    private final SecureRandom random = new SecureRandom();
    private final Set<Job> alive = new HashSet<>();
    private final Map<String, Crew> running = new LinkedHashMap<>();
    private final Map<String, Crew> waiting = new LinkedHashMap<>();
    private final Map<String, CrewTracing.Run> traces = new HashMap<>();
    private final Map<String, ScheduledFuture<?>> crewDeadlines = new HashMap<>();
    private final Map<String, PendingQuestion> pendingQuestions = new HashMap<>();
    private final Map<MessageRefKey, String> questionsByMessageRef = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<MessageRefKey, String> eldest) {
            return size() > MAX_MESSAGE_REFS;
        }
    };
    private boolean stopping;
    private boolean dispatchRetryPending;

    @Inject
    CrewService(SpecialistsConfig config, AgentConfig agent, WorkspaceConfinement workspace, CrewWorkerTurn turn,
            CrewSynthesisTurn synthesis, SecretRedactor redactor, Event<MessageCardReadyEvent> cards,
            Event<CrewLiveCardEvent> liveCards, Event<WorkflowResultReadyEvent> replies,
            Event<CrewQuestionPromptEvent> questionPrompts, Event<CrewQuestionSettledEvent> questionSettled,
            WorkloadGuards workloads, AgentMeters meters, Instance<Tracer> tracer, CrewOriginDelivery originDelivery,
            ActivityLog activityLog, AutonomyGate autonomy, GitWorktrees worktrees, SpecialistCatalog catalog,
            ToolAccessRegistry toolAccess) {
        this(config.crew(), new CrewStore(Path.of(agent.state().root(), "crews")), workspace.getWorkspacePath(),
                turn, synthesis,
                Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("crew-worker-", 0).factory()),
                cards::fireAsync, liveCards::fireAsync, replies::fireAsync, questionPrompts::fireAsync,
                questionSettled::fireAsync, redactor::redact, Clock.systemUTC(),
                workloads.policy(WorkloadContext.CREW).maxConcurrent(), newTimers(), meters, config.allowedModels(),
                CrewTracing.of(tracer), originDelivery, activityLog, autonomy, worktrees, catalog, toolAccess);
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, CrewWorkerTurn turn, Executor executor,
            Consumer<MessageCardReadyEvent> notices, UnaryOperator<String> redactor, Clock clock) {
        this(settings, store, turn, executor, notices, NO_LIVE, redactor, clock, 0);
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, CrewWorkerTurn turn, Executor executor,
            Consumer<MessageCardReadyEvent> notices, UnaryOperator<String> redactor, Clock clock, int bulkhead) {
        this(settings, store, turn, executor, notices, NO_LIVE, redactor, clock, bulkhead, newTimers());
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, CrewWorkerTurn turn, Executor executor,
            Consumer<MessageCardReadyEvent> notices, UnaryOperator<String> redactor, Clock clock, int bulkhead,
            ScheduledExecutorService timers) {
        this(settings, store, turn, executor, notices, NO_LIVE, redactor, clock, bulkhead, timers,
                AgentMeters.disabled());
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, CrewWorkerTurn turn, Executor executor,
            Consumer<MessageCardReadyEvent> notices, UnaryOperator<String> redactor, Clock clock, int bulkhead,
            ScheduledExecutorService timers, AgentMeters meters) {
        this(settings, store, turn, executor, notices, NO_LIVE, redactor, clock, bulkhead, timers, meters,
                DEFAULT_PERMITTED);
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, CrewWorkerTurn turn, Executor executor,
            Consumer<MessageCardReadyEvent> notices, UnaryOperator<String> redactor, Clock clock, int bulkhead,
            ScheduledExecutorService timers, AgentMeters meters, List<SpecialistsConfig.Tier> permitted) {
        this(settings, store, turn, NO_SYNTHESIS, executor, notices, NO_LIVE, NO_REPLIES, redactor, clock, bulkhead,
                timers, meters, permitted, CrewTracing.disabled());
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, CrewWorkerTurn turn, Executor executor,
            Consumer<MessageCardReadyEvent> notices, UnaryOperator<String> redactor, Clock clock, int bulkhead,
            ScheduledExecutorService timers, AgentMeters meters, CrewTracing tracing) {
        this(settings, store, turn, executor, notices, NO_LIVE, redactor, clock, bulkhead, timers, meters, tracing);
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, Path workspace, CrewWorkerTurn turn,
            Executor executor, Consumer<MessageCardReadyEvent> notices, UnaryOperator<String> redactor, Clock clock) {
        this(settings, store, workspace, turn, NO_SYNTHESIS, executor, notices, NO_LIVE, NO_REPLIES, redactor, clock, 0,
                newTimers(), AgentMeters.disabled(), DEFAULT_PERMITTED, CrewTracing.disabled(), null);
    }

    /** {@code notices} carries the finish card and {@code replies} the agent's own synthesized answer. */
    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, CrewWorkerTurn turn,
            CrewSynthesisTurn synthesis, Executor executor, Consumer<MessageCardReadyEvent> notices,
            Consumer<WorkflowResultReadyEvent> replies, UnaryOperator<String> redactor, Clock clock) {
        this(settings, store, turn, synthesis, executor, notices, NO_LIVE, replies, redactor, clock, 0, newTimers(),
                AgentMeters.disabled(), DEFAULT_PERMITTED);
    }

    /**
     * {@code bulkhead} is the crew workload's limit on concurrent model calls, {@code 0} for none. A crew
     * never runs more workers than that, so the extra ones queue instead of failing against the bulkhead.
     */
    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, CrewWorkerTurn turn, Executor executor,
            Consumer<MessageCardReadyEvent> notices, Consumer<CrewLiveCardEvent> liveCards,
            UnaryOperator<String> redactor, Clock clock, int bulkhead) {
        this(settings, store, turn, executor, notices, liveCards, redactor, clock, bulkhead, newTimers());
    }

    /** {@code timers} runs the worker deadlines. The service owns it and shuts it down in {@link #stop()}. */
    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, CrewWorkerTurn turn, Executor executor,
            Consumer<MessageCardReadyEvent> notices, Consumer<CrewLiveCardEvent> liveCards,
            UnaryOperator<String> redactor, Clock clock, int bulkhead, ScheduledExecutorService timers) {
        this(settings, store, turn, executor, notices, liveCards, redactor, clock, bulkhead, timers,
                AgentMeters.disabled());
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, CrewWorkerTurn turn, Executor executor,
            Consumer<MessageCardReadyEvent> notices, Consumer<CrewLiveCardEvent> liveCards,
            UnaryOperator<String> redactor, Clock clock, int bulkhead, ScheduledExecutorService timers,
            AgentMeters meters) {
        this(settings, store, turn, executor, notices, liveCards, redactor, clock, bulkhead, timers, meters,
                DEFAULT_PERMITTED);
    }

    /** {@code permitted} is the owner's model tiers, the same set specialists are held to. */
    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, CrewWorkerTurn turn, Executor executor,
            Consumer<MessageCardReadyEvent> notices, Consumer<CrewLiveCardEvent> liveCards,
            UnaryOperator<String> redactor, Clock clock, int bulkhead, ScheduledExecutorService timers,
            AgentMeters meters, List<SpecialistsConfig.Tier> permitted) {
        this(settings, store, turn, NO_SYNTHESIS, executor, notices, liveCards, NO_REPLIES, redactor, clock, bulkhead,
                timers, meters, permitted, CrewTracing.disabled());
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, CrewWorkerTurn turn, Executor executor,
            Consumer<MessageCardReadyEvent> notices, Consumer<CrewLiveCardEvent> liveCards,
            UnaryOperator<String> redactor, Clock clock, int bulkhead, ScheduledExecutorService timers,
            AgentMeters meters, CrewTracing tracing) {
        this(settings, store, turn, NO_SYNTHESIS, executor, notices, liveCards, NO_REPLIES, redactor, clock, bulkhead,
                timers, meters, DEFAULT_PERMITTED, tracing);
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, CrewWorkerTurn turn,
            CrewSynthesisTurn synthesis, Executor executor, Consumer<MessageCardReadyEvent> notices,
            Consumer<CrewLiveCardEvent> liveCards, Consumer<WorkflowResultReadyEvent> replies,
            UnaryOperator<String> redactor, Clock clock, int bulkhead, ScheduledExecutorService timers,
            AgentMeters meters, List<SpecialistsConfig.Tier> permitted) {
        this(settings, store, turn, synthesis, executor, notices, liveCards, replies, redactor, clock, bulkhead, timers,
                meters, permitted, CrewTracing.disabled());
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, CrewWorkerTurn turn,
            CrewSynthesisTurn synthesis, Executor executor, Consumer<MessageCardReadyEvent> notices,
            Consumer<CrewLiveCardEvent> liveCards, Consumer<WorkflowResultReadyEvent> replies,
            UnaryOperator<String> redactor, Clock clock, int bulkhead, ScheduledExecutorService timers,
            AgentMeters meters, List<SpecialistsConfig.Tier> permitted, CrewTracing tracing) {
        this(settings, store, null, turn, synthesis, executor, notices, liveCards, replies, redactor, clock, bulkhead,
                timers, meters, permitted, tracing, null, ActivityLog.NOOP);
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, CrewWorkerTurn turn,
            CrewSynthesisTurn synthesis, Executor executor, Consumer<MessageCardReadyEvent> notices,
            Consumer<WorkflowResultReadyEvent> replies, UnaryOperator<String> redactor, Clock clock, int bulkhead,
            ScheduledExecutorService timers, AgentMeters meters, List<SpecialistsConfig.Tier> permitted,
            CrewTracing tracing, ActivityLog activityLog) {
        this(settings, store, null, turn, synthesis, executor, notices, NO_LIVE, replies, redactor, clock, bulkhead,
                timers, meters, permitted, tracing, null, activityLog);
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, Path workspace, CrewWorkerTurn turn,
            CrewSynthesisTurn synthesis, Executor executor, Consumer<MessageCardReadyEvent> notices,
            Consumer<CrewLiveCardEvent> liveCards, Consumer<WorkflowResultReadyEvent> replies,
            UnaryOperator<String> redactor, Clock clock, int bulkhead, ScheduledExecutorService timers,
            AgentMeters meters, List<SpecialistsConfig.Tier> permitted, CrewTracing tracing,
            CrewOriginDelivery originDelivery) {
        this(settings, store, workspace, turn, synthesis, executor, notices, liveCards, replies, redactor, clock,
                bulkhead, timers, meters, permitted, tracing, originDelivery, ActivityLog.NOOP);
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, Path workspace, CrewWorkerTurn turn,
            CrewSynthesisTurn synthesis, Executor executor, Consumer<MessageCardReadyEvent> notices,
            Consumer<CrewLiveCardEvent> liveCards, Consumer<WorkflowResultReadyEvent> replies,
            Consumer<CrewQuestionPromptEvent> questionPrompts, Consumer<CrewQuestionSettledEvent> questionSettled,
            UnaryOperator<String> redactor, Clock clock, int bulkhead) {
        this(settings, store, workspace, turn, synthesis, executor, notices, liveCards, replies, questionPrompts,
                questionSettled, redactor, clock, bulkhead, newTimers(), AgentMeters.disabled(), DEFAULT_PERMITTED,
                CrewTracing.disabled(), null, ActivityLog.NOOP, AutonomyGate.OPEN, null);
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, Path workspace, CrewWorkerTurn turn,
            CrewSynthesisTurn synthesis, Executor executor, Consumer<MessageCardReadyEvent> notices,
            Consumer<CrewLiveCardEvent> liveCards, Consumer<WorkflowResultReadyEvent> replies,
            UnaryOperator<String> redactor, Clock clock, int bulkhead, ScheduledExecutorService timers,
            AgentMeters meters, List<SpecialistsConfig.Tier> permitted, CrewTracing tracing,
            CrewOriginDelivery originDelivery, ActivityLog activityLog) {
        this(settings, store, workspace, turn, synthesis, executor, notices, liveCards, replies, NO_QUESTION_PROMPTS,
                NO_QUESTION_SETTLED, redactor, clock, bulkhead, timers, meters, permitted, tracing, originDelivery,
                activityLog, AutonomyGate.OPEN, null);
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, Path workspace, CrewWorkerTurn turn,
            CrewSynthesisTurn synthesis, Executor executor, Consumer<MessageCardReadyEvent> notices,
            Consumer<CrewLiveCardEvent> liveCards, Consumer<WorkflowResultReadyEvent> replies,
            Consumer<CrewQuestionPromptEvent> questionPrompts, Consumer<CrewQuestionSettledEvent> questionSettled,
            UnaryOperator<String> redactor, Clock clock, int bulkhead, ScheduledExecutorService timers,
            AgentMeters meters, List<SpecialistsConfig.Tier> permitted, CrewTracing tracing,
            CrewOriginDelivery originDelivery, ActivityLog activityLog, AutonomyGate autonomy, GitWorktrees worktrees) {
        this(settings, store, workspace, turn, synthesis, executor, notices, liveCards, replies, questionPrompts,
                questionSettled, redactor, clock, bulkhead, timers, meters, permitted, tracing, originDelivery,
                activityLog, autonomy, worktrees, null);
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, Path workspace, CrewWorkerTurn turn,
            CrewSynthesisTurn synthesis, Executor executor, Consumer<MessageCardReadyEvent> notices,
            Consumer<CrewLiveCardEvent> liveCards, Consumer<WorkflowResultReadyEvent> replies,
            Consumer<CrewQuestionPromptEvent> questionPrompts, Consumer<CrewQuestionSettledEvent> questionSettled,
            UnaryOperator<String> redactor, Clock clock, int bulkhead, ScheduledExecutorService timers,
            AgentMeters meters, List<SpecialistsConfig.Tier> permitted, CrewTracing tracing,
            CrewOriginDelivery originDelivery, ActivityLog activityLog, AutonomyGate autonomy, GitWorktrees worktrees,
            SpecialistCatalog catalog) {
        this(settings, store, workspace, turn, synthesis, executor, notices, liveCards, replies, questionPrompts,
                questionSettled, redactor, clock, bulkhead, timers, meters, permitted, tracing, originDelivery,
                activityLog, autonomy, worktrees, catalog, null);
    }

    CrewService(SpecialistsConfig.CrewSettings settings, CrewStore store, Path workspace, CrewWorkerTurn turn,
            CrewSynthesisTurn synthesis, Executor executor, Consumer<MessageCardReadyEvent> notices,
            Consumer<CrewLiveCardEvent> liveCards, Consumer<WorkflowResultReadyEvent> replies,
            Consumer<CrewQuestionPromptEvent> questionPrompts, Consumer<CrewQuestionSettledEvent> questionSettled,
            UnaryOperator<String> redactor, Clock clock, int bulkhead, ScheduledExecutorService timers,
            AgentMeters meters, List<SpecialistsConfig.Tier> permitted, CrewTracing tracing,
            CrewOriginDelivery originDelivery, ActivityLog activityLog, AutonomyGate autonomy, GitWorktrees worktrees,
            SpecialistCatalog catalog, ToolAccessRegistry toolAccess) {
        this.catalog = catalog;
        this.toolAccess = toolAccess;
        this.worktrees = worktrees;
        this.autonomy = autonomy;
        this.workspace = workspace;
        this.synthesis = synthesis;
        this.timers = timers;
        this.meters = meters;
        this.permitted = List.copyOf(permitted);
        this.tracing = tracing;
        this.activityLog = activityLog == null ? ActivityLog.NOOP : activityLog;
        this.settings = settings;
        this.store = store;
        this.turn = turn;
        this.executor = executor;
        this.notices = notices;
        this.liveCards = liveCards;
        this.replies = replies;
        this.questionPrompts = questionPrompts;
        this.questionSettled = questionSettled;
        this.redactor = redactor;
        this.clock = clock;
        this.concurrency = bulkhead > 0 ? Math.min(settings.concurrency(), bulkhead) : settings.concurrency();
        this.bulkhead = bulkhead;
        this.originDelivery = originDelivery;
        meters.crewActive(this, CrewService::runningCrews);
        meters.crewQueued(this, CrewService::queuedCrews);
    }

    private static ScheduledExecutorService newTimers() {
        ScheduledThreadPoolExecutor timers = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "crew-deadlines");
            thread.setDaemon(true);
            return thread;
        });
        timers.setRemoveOnCancelPolicy(true);
        return timers;
    }

    /** How many workers run at once: the configured concurrency, held to the crew bulkhead when it is lower. */
    int effectiveConcurrency() {
        return concurrency;
    }

    /** Puts a crew on the board and returns without waiting for its workers. */
    synchronized Crew start(String title, List<CrewTask> tasks, CrewOrigin origin) {
        return start(title, tasks, origin, null);
    }

    /**
     * Puts a crew on the board and returns without waiting for its workers. {@code request} is what the owner
     * asked in the turn that starts it, kept redacted and bounded so the closing turn can quote it.
     */
    synchronized Crew start(String title, List<CrewTask> tasks, CrewOrigin origin, String request) {
        return startWithInputs(title, tasks, "", origin, request);
    }

    synchronized Crew startFromTemplate(String title, List<CrewTask> tasks, String inputsFrame, CrewOrigin origin,
            String request) {
        return startWithInputs(title, tasks, inputsFrame, origin, request);
    }

    private Crew startWithInputs(String title, List<CrewTask> tasks, String inputsFrame, CrewOrigin origin,
            String request) {
        if (!settings.enabled()) {
            throw new SpecialistProblem(409, "Crews are turned off.");
        }
        requireAutonomy();
        validate(title, tasks);
        List<ResolvedRole> resolvedRoles = tasks.stream()
                .map(task -> resolveTaskRole(task, catalog, permitted, toolAccess))
                .toList();
        requireRepositories(tasks);
        boolean starts = running.size() < settings.maxActive();
        if (!starts && waiting.size() >= settings.maxQueued()) {
            throw new SpecialistProblem(409, "Too many crews: " + running.size() + " running and " + waiting.size()
                    + " queued. Wait for one to finish or cancel one first.");
        }
        var now = clock.instant();
        String suffix = inputsFrame == null || inputsFrame.isEmpty() ? "" : "\n\n" + inputsFrame;
        List<CrewWorker> workers = new ArrayList<>(tasks.size());
        for (int i = 0; i < tasks.size(); i++) {
            CrewTask task = tasks.get(i);
            ResolvedRole resolved = resolvedRoles.get(i);
            workers.add(CrewWorker.queued(task.name(), task.brief() + suffix, resolved.grant(task), resolved.model(),
                    afterOf(task), task.requiresSuccess(), now)
                    .withWorktree(worktreeOf(task))
                    .withSpecialist(resolved.specialist()));
        }
        Crew crew = new Crew(newId(), title.strip(), Principals.OWNER, now, origin, false, workers,
                0, request == null || request.isBlank() ? null : bounded(request, MAX_REQUEST), null);
        store.save(crew);
        if (starts) {
            run(crew);
            Log.debugf("Crew started crew=%s workers=%d concurrency=%d", crew.id(), crew.workers().size(),
                    concurrency);
            dispatch();
            return running.getOrDefault(crew.id(), crew);
        }
        waiting.put(crew.id(), crew);
        Log.debugf("Crew queued crew=%s workers=%d position=%d", crew.id(), crew.workers().size(), waiting.size());
        publishLive(crew, CrewLiveCardEvent.Phase.STARTED, CardState.WAITING,
                Optional.of("Crew queued. Updates appear here when it starts running."));
        return crew;
    }

    private void requireRepositories(List<CrewTask> tasks) {
        for (CrewTask task : tasks) {
            CrewWorktree asked = worktreeOf(task);
            if (asked == null) {
                continue;
            }
            if (worktrees == null || !worktrees.available()) {
                throw SpecialistProblem.invalid("There is no git here, so a task cannot have a worktree.");
            }
            if (!worktrees.inWorkspace(asked.repository())) {
                throw SpecialistProblem.invalid("The repository of task '" + task.name()
                        + "' must be a folder in the workspace.");
            }
        }
    }

    private static CrewWorktree worktreeOf(CrewTask task) {
        return task.worktree() == null || task.worktree().isBlank() ? null : CrewWorktree.asked(task.worktree().strip());
    }

    private void requireAutonomy() {
        if (autonomy.holds(AutonomySource.CREW)) {
            throw new SpecialistProblem(409, autonomy.paused()
                    ? "The owner paused autonomous work, so no crew starts. Only the owner can end the pause."
                    : "Background work waits for the spending limit, so no crew starts. Only the owner can raise the limit.");
        }
    }

    /** Takes up again what the pause held: the queued workers of the running crews, and the crews that wait. */
    void onAutonomyChanged(@Observes AutonomyChanged change) {
        if (!change.paused()) {
            synchronized (this) {
                admit();
            }
        }
    }

    /**
     * Refuses the tool calls of a worker whose outcome is already decided. Cancelling or timing out interrupts
     * the worker's thread, but the model loop goes on calling tools, so every call is checked here.
     */
    @Override
    public Optional<String> refusal(String memoryId) {
        if (!ConversationId.isCrew(memoryId)) {
            return Optional.empty();
        }
        Crew ended;
        synchronized (this) {
            Job job = jobOf(ConversationId.crewId(memoryId), ConversationId.crewWorker(memoryId));
            if (job == null || job.settled || job.halted) {
                return Optional.of(STOPPED);
            }
            job.toolCalls++;
            if (job.toolCalls <= settings.maxToolCalls()) {
                return Optional.empty();
            }
            ended = settle(job, WorkerState.FAILED, null, toolCeilingError());
            job.halted = true;
        }
        close(ended, false);
        return Optional.of(toolCeilingRefusal());
    }

    private Job jobOf(String crewId, String name) {
        if (crewId == null || name == null) {
            return null;
        }
        return alive.stream()
                .filter(job -> !job.settled && job.crewId.equals(crewId) && job.name.equals(name))
                .findFirst()
                .orElse(null);
    }

    private String toolCeilingError() {
        return "stopped after " + settings.maxToolCalls() + " tool calls (qlawkus.specialists.crew.max-tool-calls)";
    }

    private String toolCeilingRefusal() {
        return "Not run: this crew worker " + toolCeilingError() + ". Stop calling tools and end your reply now.";
    }

    /** The grant of a worker of the crew that is running, or empty when the conversation is not one of them. */
    synchronized Optional<CrewGrant> grantOf(String conversation) {
        String crewId = ConversationId.crewId(conversation);
        Crew crew = crewId == null ? null : running.get(crewId);
        if (crew == null) {
            return Optional.empty();
        }
        String name = ConversationId.crewWorker(conversation);
        return crew.workers().stream().filter(worker -> worker.name().equals(name)).findFirst()
                .map(CrewWorker::grant);
    }

    /** Puts the owner's decision on the entry of the worker that asked. Anything it cannot place is ignored. */
    @Override
    public synchronized void decided(ApprovalRequest request) {
        String crewId = ConversationId.crewId(request.memoryId());
        String name = ConversationId.crewWorker(request.memoryId());
        if (crewId == null || name == null) {
            return;
        }
        boolean live = running.containsKey(crewId);
        Crew crew = live ? running.get(crewId) : store.find(crewId).orElse(null);
        if (crew == null || crew.workers().stream().noneMatch(worker -> worker.name().equals(name))) {
            return;
        }
        CrewApproval kept = new CrewApproval(request.id(), request.toolName(), request.status().name(),
                bounded(request.resultSummary(), Math.min(MAX_APPROVAL_SUMMARY, settings.maxResultChars())),
                request.decidedAt());
        Crew updated = crew.update(name, worker -> worker.withApproval(kept));
        if (live) {
            running.put(crewId, updated);
        }
        saveQuietly(updated);
    }

    /** Where a crew waits: its 1-based position in the queue and how many crews are ahead of it, running ones included. */
    record QueuePlace(int position, int ahead) {
    }

    synchronized Optional<QueuePlace> placeOf(String id) {
        int position = 0;
        for (String queued : waiting.keySet()) {
            position++;
            if (queued.equals(id)) {
                return Optional.of(new QueuePlace(position, running.size() + position - 1));
            }
        }
        return Optional.empty();
    }

    synchronized double runningCrews() {
        return stopping ? 0 : running.size();
    }

    synchronized double queuedCrews() {
        return stopping ? 0 : waiting.size();
    }

    public synchronized Crew status(String id) {
        Crew live = id == null ? null : running.getOrDefault(id, waiting.get(id));
        if (live != null) {
            return live;
        }
        return store.find(id).orElseThrow(() -> new SpecialistProblem(404, "That crew does not exist."));
    }

    synchronized boolean hasActiveCrews() {
        return !running.isEmpty() || !waiting.isEmpty();
    }

    boolean hasCrews() {
        return hasActiveCrews() || store.hasCrews();
    }

    public synchronized List<Crew> list() {
        return store.list();
    }

    public enum RetryCaller {
        OWNER,
        AGENT
    }

    public static boolean canRetry(WorkerState state, RetryCaller caller) {
        if (state == WorkerState.FAILED || state == WorkerState.TIMEOUT) {
            return true;
        }
        return caller == RetryCaller.OWNER && state == WorkerState.INTERRUPTED;
    }

    synchronized boolean isActive(String id) {
        return id != null && (running.containsKey(id) || waiting.containsKey(id));
    }

    synchronized Optional<String> activeCrewForTask(String taskId) {
        if (taskId == null || taskId.isBlank()) {
            return Optional.empty();
        }
        for (Crew crew : running.values()) {
            if (taskId.equals(crew.origin().scheduledTaskId()) && !crew.settled()) {
                return Optional.of(crew.id());
            }
        }
        for (Crew crew : waiting.values()) {
            if (taskId.equals(crew.origin().scheduledTaskId()) && !crew.settled()) {
                return Optional.of(crew.id());
            }
        }
        for (Crew crew : store.list()) {
            if (taskId.equals(crew.origin().scheduledTaskId()) && !crew.settled()) {
                return Optional.of(crew.id());
            }
        }
        return Optional.empty();
    }

    /** Cancels what has not finished. A crew that is already over is returned as it is. */
    public Crew cancel(String id) {
        Crew cancelled;
        List<CrewQuestionSettledEvent> settledQuestions;
        synchronized (this) {
            Crew crew = id == null ? null : running.getOrDefault(id, waiting.get(id));
            if (crew == null) {
                return status(id);
            }
            var now = clock.instant();
            settledQuestions = cancelPendingQuestions(id, null, now);
            Crew current = running.getOrDefault(id, waiting.getOrDefault(id, crew));
            List<CrewWorker> unfinished = unfinished(current);
            Crew closed = current.update(worker -> worker.state().isFinished() ? worker
                    : worker.finished(WorkerState.CANCELLED, now, null, null));
            unfinished.forEach(worker -> meterWorker(worker.startedAt(), WorkerState.CANCELLED, now));
            CrewTracing.Run trace = traceOf(id);
            unfinished.forEach(worker -> trace.workerEnded(worker.name(), AgentMeters.WORKER_CANCELLED, false));
            trace.event("cancelled");
            alive.stream().filter(job -> job.crewId.equals(id)).forEach(Job::abandon);
            cancelled = conclude(closed, AgentMeters.CREW_CANCELLED);
        }
        publishQuestionSettled(settledQuestions);
        close(cancelled, true);
        return cancelled;
    }

    /** Cancels one queued or running worker without stopping the other workers of its crew. */
    public Crew cancelWorker(String crewId, String workerName) {
        if (workerName == null || workerName.isBlank()) {
            throw SpecialistProblem.invalid("Worker name must not be blank.");
        }
        Crew finished = null;
        Crew current;
        List<CrewQuestionSettledEvent> settledQuestions = List.of();
        synchronized (this) {
            Crew crew = crewId == null ? null : running.getOrDefault(crewId, waiting.get(crewId));
            if (crew == null) {
                status(crewId);
                throw SpecialistProblem.invalid("Crew " + crewId + " has already finished.");
            }
            CrewWorker target = findWorker(crew, workerName);
            if (target.state().isFinished()) {
                throw SpecialistProblem.invalid("Worker '" + workerName + "' is already " + target.state() + ".");
            }
            var now = clock.instant();
            if (waiting.containsKey(crewId)) {
                Crew updated = crew.update(workerName, worker -> worker.finished(WorkerState.CANCELLED, now, null, null));
                updated = resolveDependencies(updated, null, now);
                if (updated.settled()) {
                    finished = conclude(updated, outcomeOf(updated));
                    current = finished;
                } else {
                    waiting.put(crewId, updated);
                    saveQuietly(updated);
                    current = updated;
                }
            } else {
                settledQuestions = cancelPendingQuestions(crewId, workerName, now);
                Job job = jobOf(crewId, workerName);
                if (job != null) {
                    job.cancelDeadline();
                    finished = settle(job, WorkerState.CANCELLED, null, null);
                    job.interrupt();
                } else {
                    Crew latest = running.getOrDefault(crewId, crew);
                    Crew updated = latest.update(workerName,
                            worker -> worker.finished(WorkerState.CANCELLED, now, null, null));
                    meterWorker(null, WorkerState.CANCELLED, now);
                    CrewTracing.Run trace = traceOf(crewId);
                    trace.workerEnded(workerName, AgentMeters.WORKER_CANCELLED, false);
                    updated = resolveDependencies(updated, trace, now);
                    running.put(crewId, updated);
                    if (updated.settled()) {
                        finished = conclude(updated, outcomeOf(updated));
                    } else {
                        saveQuietly(updated);
                    }
                }
                current = finished != null ? finished : running.getOrDefault(crewId, crew);
            }
        }
        publishQuestionSettled(settledQuestions);
        close(finished, false);
        return current;
    }

    /**
     * Retries a worker that ended {@code FAILED}, {@code TIMEOUT} or {@code INTERRUPTED} with the same grant and
     * an optional note.
     */
    public Crew retryWorker(String crewId, String workerName, String note) {
        return retryWorker(crewId, workerName, note, RetryCaller.OWNER, Principals.OWNER, false);
    }

    /** The same with an explicit caller and note attribution, written after reading content from outside or not. */
    Crew retryWorker(String crewId, String workerName, String note, RetryCaller caller, String actor,
            boolean readOutside) {
        return retryWithState(crewId, workerName, note, caller, actor, readOutside).crew();
    }

    /** Handles {@code /retry [<crew id> <worker> [note]]} for the owner without calling the coordinator model. */
    CrewInteraction.Outcome retryWorkerCommand(String crewId, String workerName, String note, String actor) {
        if (crewId == null || crewId.isBlank()) {
            return retryOnlyCandidate(actor);
        }
        if (workerName == null || workerName.isBlank()) {
            return new CrewInteraction.Outcome(false, false, "Usage: /retry [<crew id> <worker> [note]].");
        }
        try {
            RetryResult retried = retryWithState(crewId, workerName, note, RetryCaller.OWNER, actor, false);
            return new CrewInteraction.Outcome(true, false,
                    retriedMessage(crewId, workerName, retried.previousState() == WorkerState.INTERRUPTED));
        } catch (SpecialistProblem failure) {
            return new CrewInteraction.Outcome(false, false, failure.getMessage());
        }
    }

    private record RetryResult(Crew crew, WorkerState previousState) {
    }

    private record RetryCandidate(Crew crew, CrewWorker worker) {
    }

    private RetryResult retryWithState(String crewId, String workerName, String note, RetryCaller caller, String actor,
            boolean readOutside) {
        if (workerName == null || workerName.isBlank()) {
            throw SpecialistProblem.invalid("Worker name must not be blank.");
        }
        String cleanNote = validateOptionalNote(note);
        requireAutonomy();
        synchronized (this) {
            Crew crew = crewId == null ? null : running.getOrDefault(crewId, waiting.get(crewId));
            boolean fromStore = false;
            if (crew == null) {
                crew = store.find(crewId).orElseThrow(() -> new SpecialistProblem(404, "That crew does not exist."));
                fromStore = true;
            }
            CrewWorker target = findWorker(crew, workerName);
            WorkerState previousState = target.state();
            if (!canRetry(previousState, caller)) {
                if (previousState == WorkerState.INTERRUPTED) {
                    throw SpecialistProblem.invalid("Worker '" + workerName
                            + "' was interrupted by a restart and may have partly run. Only the owner can retry it"
                            + " (with /retry or from the console).");
                }
                String allowed = caller == RetryCaller.OWNER ? "FAILED, TIMEOUT or INTERRUPTED" : "FAILED or TIMEOUT";
                throw SpecialistProblem.invalid("Worker '" + workerName + "' cannot be retried from state "
                        + previousState + "; only " + allowed + " workers can be retried.");
            }
            if (target.worktree() != null && alive.stream()
                    .anyMatch(job -> job.crewId.equals(crewId) && job.name.equals(workerName))) {
                throw new SpecialistProblem(409, "Worker '" + workerName
                        + "' is still stopping in its worktree. Retry it in a moment.");
            }
            int totalRuns = totalRuns(crew);
            if (totalRuns >= settings.maxWorkers()) {
                throw SpecialistProblem.invalid("Worker retry limit reached (" + totalRuns + " of "
                        + settings.maxWorkers() + " runs).");
            }
            var now = clock.instant();
            CrewWorker baseRetried = target.retried(now);
            CrewWorker retried = cleanNote == null ? baseRetried
                    : baseRetried.withNote(new CrewNote(newId(), noted(cleanNote, readOutside), NoteStatus.QUEUED,
                            now, null, actor));
            Crew updated = crew.update(workerName, ignored -> retried);
            if (!fromStore) {
                if (running.containsKey(crewId)) {
                    running.put(crewId, updated);
                    saveQuietly(updated);
                    dispatch();
                    return new RetryResult(running.getOrDefault(crewId, updated), previousState);
                }
                waiting.put(crewId, updated);
                saveQuietly(updated);
                return new RetryResult(updated, previousState);
            }
            boolean starts = running.size() < settings.maxActive();
            if (!starts && waiting.size() >= settings.maxQueued()) {
                throw new SpecialistProblem(409, "Too many crews: " + running.size() + " running and " + waiting.size()
                        + " queued. Wait for one to finish or cancel one first.");
            }
            Crew reopened = new Crew(updated.id(), updated.title(), updated.principal(), updated.createdAt(),
                    updated.origin(), false, updated.workers(), updated.tokens(), updated.request(), null);
            store.save(reopened);
            if (starts) {
                run(reopened);
                dispatch();
                return new RetryResult(running.getOrDefault(reopened.id(), reopened), previousState);
            }
            waiting.put(reopened.id(), reopened);
            return new RetryResult(reopened, previousState);
        }
    }

    private CrewInteraction.Outcome retryOnlyCandidate(String actor) {
        List<RetryCandidate> candidates = retryableCandidates();
        if (candidates.isEmpty()) {
            return new CrewInteraction.Outcome(false, false,
                    "No failed, timed out or interrupted worker to retry.");
        }
        if (candidates.size() > 1) {
            return new CrewInteraction.Outcome(false, false, describeRetryChoices(candidates));
        }
        RetryCandidate only = candidates.getFirst();
        try {
            RetryResult retried = retryWithState(only.crew().id(), only.worker().name(), null, RetryCaller.OWNER,
                    actor, false);
            return new CrewInteraction.Outcome(true, false,
                    retriedMessage(only.crew().id(), only.worker().name(),
                            retried.previousState() == WorkerState.INTERRUPTED));
        } catch (SpecialistProblem failure) {
            return new CrewInteraction.Outcome(false, false, failure.getMessage());
        }
    }

    private List<RetryCandidate> retryableCandidates() {
        synchronized (this) {
            Map<String, Crew> latest = new LinkedHashMap<>();
            for (Crew crew : running.values()) {
                latest.put(crew.id(), crew);
            }
            for (Crew crew : waiting.values()) {
                latest.putIfAbsent(crew.id(), crew);
            }
            for (Crew crew : store.list()) {
                latest.putIfAbsent(crew.id(), crew);
            }
            List<RetryCandidate> candidates = new ArrayList<>();
            for (Crew crew : latest.values()) {
                for (CrewWorker worker : crew.workers()) {
                    if (canRetry(worker.state(), RetryCaller.OWNER)) {
                        candidates.add(new RetryCandidate(crew, worker));
                    }
                }
            }
            return candidates;
        }
    }

    private static String retriedMessage(String crewId, String workerName, boolean wasInterrupted) {
        return wasInterrupted
                ? "Retried worker " + workerName + " in crew " + crewId
                        + ". It was interrupted by a restart and may have partly run."
                : "Retried worker " + workerName + " in crew " + crewId + ".";
    }

    private static String describeRetryChoices(List<RetryCandidate> candidates) {
        int limit = Math.min(candidates.size(), 10);
        StringBuilder text = new StringBuilder(
                "More than one worker can be retried. Run /retry <crew id> <worker>:");
        for (int i = 0; i < limit; i++) {
            RetryCandidate candidate = candidates.get(i);
            text.append("\n- ").append(candidate.crew().id()).append(' ')
                    .append(candidate.worker().name()).append(" (").append(candidate.worker().state());
            if (candidate.worker().state() == WorkerState.INTERRUPTED) {
                text.append(", may have partly run");
            }
            text.append(") \"").append(candidate.crew().title()).append('"');
        }
        if (candidates.size() > limit) {
            text.append("\n... and ").append(candidates.size() - limit).append(" more.");
        }
        return text.toString();
    }

    void onStart(@Observes StartupEvent event) {
        if (concurrency < settings.concurrency()) {
            Log.infof("Crew concurrency %d is held to %d by the crew bulkhead; the other workers wait their turn",
                    settings.concurrency(), bulkhead);
        }
        Log.infof("Crews: %d at a time, %d may queue, workers of an unfinished crew %s on restart",
                settings.maxActive(), settings.maxQueued(), settings.resumeOnStart() ? "resume" : "are cancelled");
        try {
            recover();
        } catch (RuntimeException failure) {
            Log.warnf("Crews left unfinished could not be recovered (%s)", failure.getClass().getSimpleName());
        }
    }

    void onStop(@Observes ShutdownEvent event) {
        stop();
    }

    /**
     * Settles what a previous process left unfinished. With {@code resume-on-start}, a worker that was running
     * becomes {@code INTERRUPTED} and is never run again, because a turn with tools is not idempotent, while a
     * worker that never started runs. A crew that had started keeps its place ahead of the ones still queued,
     * and the queued ones keep their order. Without it, every unfinished worker is cancelled.
     */
    void recover() {
        List<Crew> recovered = new ArrayList<>();
        List<CrewQuestionSettledEvent> settledQuestions = new ArrayList<>();
        releaseLeftWorktrees();
        synchronized (this) {
            List<Crew> unfinished = new ArrayList<>();
            for (Crew crew : store.list()) {
                if (running.containsKey(crew.id()) || waiting.containsKey(crew.id())) {
                    continue;
                }
                if (crew.settled()) {
                    Crew cleaned = cancelStoredQuestions(crew, clock.instant(), settledQuestions);
                    if (cleaned != crew) {
                        store.save(cleaned);
                    }
                    if (!cleaned.notified()) {
                        recovered.add(cleaned);
                    }
                    continue;
                }
                unfinished.add(crew);
            }
            unfinished.sort(Comparator.comparing(Crew::createdAt));
            if (settings.resumeOnStart()) {
                resume(unfinished, recovered, settledQuestions);
            } else {
                unfinished.forEach(crew -> cancelUnfinished(crew, recovered, settledQuestions));
            }
            prune();
            dispatch();
        }
        publishQuestionSettled(settledQuestions);
        recovered.forEach(this::notice);
    }

    private void cancelUnfinished(Crew crew, List<Crew> recovered,
            List<CrewQuestionSettledEvent> settledQuestions) {
        var now = clock.instant();
        List<CrewWorker> unfinished = unfinished(crew);
        unfinished.forEach(worker -> turn.forget(ConversationId.crew(crew.id(), worker.name())));
        Crew closed = crew.update(worker -> worker.state().isFinished() ? worker
                : worker.finished(WorkerState.CANCELLED, now, null, null));
        closed = cancelStoredQuestions(closed, now, settledQuestions);
        store.save(closed);
        recovered.add(closed);
        unfinished.forEach(worker -> meterWorker(worker.startedAt(), WorkerState.CANCELLED, now));
        finish(closed, AgentMeters.CREW_ABANDONED, now);
    }

    private void resume(List<Crew> unfinished, List<Crew> recovered,
            List<CrewQuestionSettledEvent> settledQuestions) {
        var now = clock.instant();
        List<Crew> started = new ArrayList<>();
        List<Crew> notStarted = new ArrayList<>();
        for (Crew crew : unfinished) {
            boolean hadStarted = crew.workers().stream().anyMatch(worker -> worker.state() != WorkerState.QUEUED);
            List<CrewWorker> interrupted = crew.workers().stream()
                    .filter(worker -> worker.state() == WorkerState.RUNNING).toList();
            interrupted.forEach(worker -> turn.forget(ConversationId.crew(crew.id(), worker.name())));
            Crew updated = crew.update(worker -> worker.state() == WorkerState.RUNNING
                    ? worker.finished(WorkerState.INTERRUPTED, now, null, null)
                    : worker);
            interrupted.forEach(worker -> meterWorker(worker.startedAt(), WorkerState.INTERRUPTED, now));
            updated = resolveDependencies(updated, null, now);
            updated = cancelStoredQuestions(updated, now, settledQuestions);
            if (updated.settled()) {
                store.save(updated);
                recovered.add(updated);
                finish(updated, AgentMeters.CREW_ABANDONED, now);
                continue;
            }
            store.save(updated);
            Log.debugf("Crew resumed crew=%s interrupted=%d queued=%d", updated.id(), interrupted.size(),
                    count(updated, WorkerState.QUEUED));
            (hadStarted ? started : notStarted).add(updated);
        }
        started.addAll(notStarted);
        for (Crew crew : started) {
            if (!autonomy.closed() && running.size() < settings.maxActive()) {
                run(crew);
            } else {
                waiting.put(crew.id(), crew);
            }
        }
    }

    private static Crew cancelStoredQuestions(Crew crew, Instant now, List<CrewQuestionSettledEvent> events) {
        Crew updated = crew;
        for (CrewWorker worker : crew.workers()) {
            if (!worker.state().isFinished()) {
                continue;
            }
            for (CrewQuestion question : worker.questions()) {
                if (question.state() != QuestionState.PENDING) {
                    continue;
                }
                CrewQuestion cancelled = question.settled(QuestionState.CANCELLED, now, null, null);
                updated = updated.update(worker.name(), target -> target.withQuestion(cancelled));
                MessageCard promptCard = CrewCards.question(crew, worker, question);
                MessageCard settledCard = CrewCards.questionSettled(promptCard, CardState.FAILED,
                        QUESTION_STOPPED_LINE);
                events.add(new CrewQuestionSettledEvent(question.id(), settledCard, question.providerId(),
                        question.chatId(), question.messageId()));
            }
        }
        return updated;
    }

    /** Interrupts the workers and leaves the board as it is, so the next start resumes or cancels what was unfinished. */
    synchronized void stop() {
        stopping = true;
        for (PendingQuestion pq : new ArrayList<>(pendingQuestions.values())) {
            pq.resolved = true;
            if (pq.timeout != null) {
                pq.timeout.cancel(false);
            }
            pq.future.complete(STOPPED);
        }
        pendingQuestions.clear();
        alive.forEach(Job::interrupt);
        alive.forEach(Job::cancelDeadline);
        crewDeadlines.values().forEach(deadline -> deadline.cancel(false));
        crewDeadlines.clear();
        traces.values().forEach(CrewTracing.Run::interrupted);
        traces.clear();
        timers.shutdownNow();
    }

    private synchronized void retryDispatch() {
        dispatchRetryPending = false;
        dispatch();
    }

    private void dispatch() {
        Set<String> blocked = new HashSet<>();
        while (!stopping && !autonomy.closed() && alive.size() < concurrency) {
            Crew crew = null;
            CrewWorker next = null;
            for (Crew candidate : running.values()) {
                if (blocked.contains(candidate.id())) {
                    continue;
                }
                next = candidate.workers().stream()
                        .filter(worker -> worker.state() == WorkerState.QUEUED && isReady(candidate, worker))
                        .findFirst().orElse(null);
                if (next != null) {
                    crew = candidate;
                    break;
                }
            }
            if (next == null) {
                return;
            }
            var now = clock.instant();
            CrewTracing.Run trace = traceOf(crew.id());
            String body = CrewResultFrame.workerPrompt("", crew, next);
            Job job = new Job(crew.id(), next.name(), body, crew.origin(), now, next.model(), trace,
                    next.worktree(), next.specialist());
            long timeoutMillis = settings.workerTimeout().toMillis();
            job.remainingTimeoutMillis = timeoutMillis;
            Crew updated = crew.update(next.name(), worker -> worker.started(now));
            // Recovery may run a QUEUED worker again. Never start its side effects before the claim is durable.
            try {
                store.save(updated);
            } catch (SpecialistProblem failure) {
                Log.warnf("Crew %s stays queued until the board can be saved", crew.id());
                blocked.add(crew.id());
                if (!dispatchRetryPending) {
                    dispatchRetryPending = true;
                    timers.schedule(this::retryDispatch, 5, TimeUnit.SECONDS);
                }
                continue;
            }
            trace.started(next.name());
            running.put(crew.id(), updated);
            alive.add(job);
            executor.execute(() -> work(job));
            if (timeoutMillis > 0) {
                job.deadlineArmedAt = now;
                job.deadline = timers.schedule(() -> expire(job), timeoutMillis, TimeUnit.MILLISECONDS);
            }
        }
    }

    private void work(Job job) {
        String output = null;
        Throwable failure = null;
        boolean readOutside = false;
        try {
            if (job.attach()) {
                output = runTurn(job, prepared(job));
                readOutside = readOutside(ConversationId.crew(job.crewId, job.name));
            }
        } catch (RuntimeException | Error caught) {
            failure = caught;
        } finally {
            Crew finished;
            CrewWorker worker = null;
            Crew board = null;
            boolean lateReturn;
            boolean release;
            synchronized (this) {
                lateReturn = failure != null && alreadyEnded(job);
                job.thread = null;
                clearCancellationInterrupt();
                job.cancelDeadline();
                release = job.holds && !stopping;
            }
            CrewWorktree left = release ? released(job.crewId, job.name, job.worktree.repository()) : null;
            synchronized (this) {
                if (left != null) {
                    record(job.crewId, job.name, left);
                }
                if (failure == null) {
                    if (readOutside && !job.settled) {
                        running.computeIfPresent(job.crewId,
                                (id, crew) -> crew.update(job.name, CrewWorker::withReadOutside));
                    }
                    finished = settle(job, WorkerState.DONE, bounded(output, settings.maxResultChars()), null);
                } else if (job.halted
                        || FailureChain.first(failure, ModelScope.BudgetExhausted.class).isPresent()) {
                    finished = settle(job, WorkerState.CANCELLED, null, null);
                } else if (failure instanceof MissingRoleException missingRole) {
                    finished = settle(job, WorkerState.FAILED, null, missingRole.getMessage());
                } else if (failure instanceof WorktreeException refused) {
                    finished = settle(job, WorkerState.FAILED, null, "no worktree: " + refused.getMessage());
                } else {
                    finished = settle(job, WorkerState.FAILED, null, ModelProblems.summarize(failure));
                }
                board = finished != null ? finished : running.get(job.crewId);
                if (board != null) {
                    worker = board.workers().stream().filter(candidate -> candidate.name().equals(job.name))
                            .findFirst().orElse(null);
                }
                alive.remove(job);
                dispatch();
            }
            logWorkerOutcome(job, board, worker, failure, lateReturn);
            close(finished, false);
        }
    }

    private void logWorkerOutcome(Job job, Crew crew, CrewWorker worker, Throwable failure, boolean lateReturn) {
        if (worker == null || !worker.state().isFinished() || worker.state() == WorkerState.DONE) {
            return;
        }
        if (lateReturn) {
            Log.debugf("Crew %s worker %s stopped after settle (%s)", job.crewId, job.name,
                    ModelProblems.summarize(failure));
            return;
        }
        switch (worker.state()) {
            case FAILED -> Log.warnf("Crew %s worker %s failed (%s)", job.crewId, job.name, worker.error());
            case TIMEOUT -> Log.infof("Crew %s worker %s stopped (timeout)", job.crewId, job.name);
            case CANCELLED -> {
                String reason = worker.error() == null || worker.error().isBlank() ? "cancelled" : worker.error();
                Log.infof("Crew %s worker %s stopped (%s)", job.crewId, job.name, reason);
            }
            case INTERRUPTED -> Log.infof("Crew %s worker %s stopped (interrupted)", job.crewId, job.name);
            case DONE, QUEUED, RUNNING -> {
            }
        }
    }

    /** The prompt of the worker, with any specialist role and worktree added next to the prefix. */
    private String prepared(Job job) {
        SpecialistDefinition role = job.specialist == null ? null : resolveRoleForDispatch(job.specialist);
        String prompt = workerPromptPrefix(role) + job.prompt;
        if (job.worktree == null) {
            return prompt;
        }
        if (worktrees == null) {
            throw new WorktreeException("There is no git here.");
        }
        String branch = "crew/" + job.crewId + "-" + job.name;
        Worktree held = worktrees.hold(holder(job.crewId, job.name), job.worktree.repository(), branch);
        synchronized (this) {
            job.holds = true;
            record(job.crewId, job.name,
                    new CrewWorktree(job.worktree.repository(), held.path(), held.branch()));
        }
        return prompt + WORKTREE_PROMPT.formatted(held.path(), held.branch());
    }

    private SpecialistDefinition resolveRoleForDispatch(String roleId) {
        if (catalog == null) {
            throw new MissingRoleException("role '" + roleId + "' is no longer available");
        }
        try {
            return catalog.resolveEnabled(roleId);
        } catch (SpecialistProblem unavailable) {
            throw new MissingRoleException("role '" + roleId + "' is no longer available");
        }
    }

    private static String holder(String crewId, String name) {
        return HOLDER_PREFIX + crewId + "/" + name;
    }

    /** Applies the rule to the worktree of a worker that ended; {@code null} when that could not be done. */
    private CrewWorktree released(String crewId, String name, String repository) {
        try {
            return worktrees.release(holder(crewId, name))
                    .map(kept -> new CrewWorktree(repository, kept.path(), kept.branch()))
                    .orElseGet(() -> CrewWorktree.asked(repository));
        } catch (RuntimeException failure) {
            Log.warnf("The worktree of crew %s worker %s was left as it is (%s)", crewId, name,
                    failure.getClass().getSimpleName());
            return null;
        }
    }

    private synchronized void record(String crewId, String name, CrewWorktree worktree) {
        Crew live = running.getOrDefault(crewId, waiting.get(crewId));
        Crew crew = live != null ? live : store.find(crewId).orElse(null);
        if (crew == null) {
            return;
        }
        Crew updated = crew.update(name, worker -> worker.withWorktree(worktree));
        if (running.containsKey(crewId)) {
            running.put(crewId, updated);
        } else if (waiting.containsKey(crewId)) {
            waiting.put(crewId, updated);
        }
        saveQuietly(updated);
    }

    /**
     * Applies the rule to the worktrees a previous process left marked in use. Called before any worker starts, so
     * none of them is being worked in.
     */
    private void releaseLeftWorktrees() {
        if (worktrees == null) {
            return;
        }
        try {
            for (String holder : worktrees.activeHolders()) {
                int slash = holder.indexOf('/');
                if (!holder.startsWith(HOLDER_PREFIX) || slash < 0) {
                    continue;
                }
                String crewId = holder.substring(HOLDER_PREFIX.length(), slash);
                String name = holder.substring(slash + 1);
                String repository = store.find(crewId).flatMap(crew -> crew.workers().stream()
                        .filter(worker -> worker.name().equals(name) && worker.worktree() != null).findFirst())
                        .map(worker -> worker.worktree().repository()).orElse(null);
                CrewWorktree left = released(crewId, name, repository);
                if (left != null) {
                    record(crewId, name, left);
                }
            }
        } catch (RuntimeException failure) {
            Log.warnf("Worktrees left by crews could not be checked (%s)", failure.getClass().getSimpleName());
        }
    }

    private String runTurn(Job job, String prompt) {
        MDC.put(CREW_MDC, job.crewId);
        try (Scope ignored = job.trace.enter(job.name)) {
            return ModelScope.callAs(servedName(job.model), job,
                    () -> turn.run(ConversationId.crew(job.crewId, job.name), prompt, job.origin));
        } finally {
            MDC.remove(CREW_MDC);
        }
    }

    static String servedName(SpecialistsConfig.Tier tier) {
        return switch (tier) {
            case DEFAULT -> null;
            case FALLBACK -> ServedTier.FALLBACK;
            case PRIMARY -> ServedTier.PRIMARY;
            case SECONDARY -> ServedTier.SECONDARY;
        };
    }

    /** Adds the tokens one model answer reported to both the worker and the crew for observability. */
    private void spend(Job job, int tokens) {
        synchronized (this) {
            Crew crew = running.get(job.crewId);
            if (crew == null) {
                return;
            }
            crew = crew.withTokens(crew.tokens() + tokens)
                    .update(job.name, worker -> worker.withTokens(worker.tokens() + tokens));
            running.put(crew.id(), crew);
            meters.crewWorkerTokens(tokens);
            saveQuietly(crew);
        }
    }

    /**
     * Clears the interrupt a timeout or a cancellation may have left on this thread, so a thread that is
     * reused is never handed on interrupted. The outcome has already been decided, so nothing is lost.
     */
    private static void clearCancellationInterrupt() {
        Thread.interrupted();
    }

    private void expire(Job job) {
        Crew finished;
        List<CrewQuestionSettledEvent> settledQuestions;
        synchronized (this) {
            if (job.settled || stopping) {
                return;
            }
            settledQuestions = cancelPendingQuestions(job.crewId, job.name, clock.instant());
            finished = settle(job, WorkerState.TIMEOUT, null, null);
            job.interrupt();
        }
        publishQuestionSettled(settledQuestions);
        close(finished, false);
    }

    private void expireCrew(String crewId) {
        Crew finished;
        List<CrewQuestionSettledEvent> settledQuestions;
        synchronized (this) {
            if (stopping) {
                return;
            }
            Crew crew = running.get(crewId);
            if (crew == null || crew.settled()) {
                return;
            }
            var now = clock.instant();
            settledQuestions = cancelPendingQuestions(crewId, null, now);
            Crew current = running.getOrDefault(crewId, crew);
            List<CrewWorker> unfinished = unfinished(current);
            Crew closed = current.update(worker -> {
                if (worker.state().isFinished()) {
                    return worker;
                }
                if (worker.state() == WorkerState.RUNNING) {
                    return worker.finished(WorkerState.TIMEOUT, now, null, null);
                }
                return worker.finished(WorkerState.CANCELLED, now, null, CREW_TIMEOUT_ERROR);
            });
            CrewTracing.Run trace = traceOf(crewId);
            for (CrewWorker worker : unfinished) {
                WorkerState outcome = worker.state() == WorkerState.RUNNING ? WorkerState.TIMEOUT
                        : WorkerState.CANCELLED;
                meterWorker(worker.startedAt(), outcome, now);
                trace.workerEnded(worker.name(), workerOutcome(outcome), outcome == WorkerState.TIMEOUT);
            }
            trace.event("timeout");
            alive.stream().filter(job -> job.crewId.equals(crewId)).forEach(Job::abandon);
            finished = conclude(closed, outcomeOf(closed));
        }
        publishQuestionSettled(settledQuestions);
        close(finished, false);
    }

    /** Records a worker's outcome once. Returns the crew when this was its last unfinished worker. */
    private Crew settle(Job job, WorkerState state, String output, String error) {
        if (stopping || job.settled) {
            return null;
        }
        job.settled = true;
        Crew crew = running.get(job.crewId);
        if (crew == null) {
            return null;
        }
        var now = clock.instant();
        List<CrewQuestionSettledEvent> settledQuestions = cancelPendingQuestions(job.crewId, job.name, now);
        Crew latest = running.getOrDefault(job.crewId, crew);
        Crew updated = latest.update(job.name, worker -> worker.finished(state, now, output, error));
        meterWorker(job.startedAt, state, now);
        job.trace.workerEnded(job.name, workerOutcome(state),
                state == WorkerState.FAILED || state == WorkerState.TIMEOUT);
        updated = resolveDependencies(updated, job.trace, now);
        running.put(job.crewId, updated);
        if (updated.settled()) {
            Crew concluded = conclude(updated, outcomeOf(updated));
            publishQuestionSettledAsync(settledQuestions);
            return concluded;
        }
        saveQuietly(updated);
        publishQuestionSettledAsync(settledQuestions);
        Crew progressCrew = updated;
        progressCrew.workers().stream().filter(worker -> worker.name().equals(job.name)).findFirst()
                .ifPresent(worker -> publishLive(progressCrew, CrewLiveCardEvent.Phase.PROGRESS, CardState.WORKING,
                        Optional.of("**" + worker.name() + "** finished as " + worker.state() + ".")));
        return null;
    }

    private Crew resolveDependencies(Crew crew, CrewTracing.Run trace, Instant now) {
        boolean changed = true;
        while (changed) {
            changed = false;
            Map<String, CrewWorker> byName = workersByName(crew);
            for (CrewWorker worker : crew.workers()) {
                if (worker.state() != WorkerState.QUEUED || !worker.requiresSuccess() || !isReady(byName, worker)) {
                    continue;
                }
                CrewWorker failed = firstNonDonePredecessor(byName, worker);
                if (failed != null) {
                    String reason = "cancelled: predecessor " + failed.name() + " ended as " + failed.state();
                    crew = crew.update(worker.name(),
                            target -> target.finished(WorkerState.CANCELLED, now, null, reason));
                    meterWorker(null, WorkerState.CANCELLED, now);
                    if (trace != null) {
                        trace.workerEnded(worker.name(), AgentMeters.WORKER_CANCELLED, false);
                    }
                    changed = true;
                    break;
                }
            }
        }
        return crew;
    }

    private static boolean isReady(Crew crew, CrewWorker worker) {
        return worker.after().isEmpty() || isReady(workersByName(crew), worker);
    }

    private static boolean isReady(Map<String, CrewWorker> byName, CrewWorker worker) {
        for (String dependency : worker.after()) {
            CrewWorker predecessor = byName.get(dependency);
            if (predecessor == null || !predecessor.state().isFinished()) {
                return false;
            }
        }
        return true;
    }

    private static CrewWorker firstNonDonePredecessor(Map<String, CrewWorker> byName, CrewWorker worker) {
        for (String dependency : worker.after()) {
            CrewWorker predecessor = byName.get(dependency);
            if (predecessor != null && predecessor.state() != WorkerState.DONE) {
                return predecessor;
            }
        }
        return null;
    }

    private static Map<String, CrewWorker> workersByName(Crew crew) {
        Map<String, CrewWorker> byName = new HashMap<>();
        for (CrewWorker candidate : crew.workers()) {
            byName.put(candidate.name(), candidate);
        }
        return byName;
    }

    /** Writes the final board, drops the crew from the running or waiting set and starts the next waiting crew. */
    private Crew conclude(Crew crew, String outcome) {
        ScheduledFuture<?> deadline = crewDeadlines.remove(crew.id());
        if (deadline != null) {
            deadline.cancel(false);
        }
        var now = clock.instant();
        Crew finished = crew.markNotified();
        saveQuietly(finished);
        running.remove(crew.id());
        waiting.remove(crew.id());
        prune();
        CrewTracing.Run trace = traceOf(crew.id());
        traces.remove(crew.id());
        try (Scope ignored = trace.enter()) {
            finish(finished, outcome, now);
        }
        trace.crewEnded(outcome, AgentMeters.CREW_FAILED.equals(outcome));
        publishLive(finished, CrewLiveCardEvent.Phase.SETTLED, settledCardState(finished),
                Optional.of("Crew settled."));
        admit();
        return finished;
    }

    private void admit() {
        var next = waiting.values().iterator();
        while (!stopping && !autonomy.closed() && running.size() < settings.maxActive() && next.hasNext()) {
            Crew crew = next.next();
            next.remove();
            run(crew);
            Log.debugf("Crew started crew=%s workers=%d concurrency=%d", crew.id(), crew.workers().size(),
                    concurrency);
        }
        dispatch();
    }

    /** Moves a crew into the running set and opens its trace, with a span for each worker that has not run yet. */
    private void run(Crew crew) {
        running.put(crew.id(), crew);
        traces.put(crew.id(), tracing.begin(crew.id(), crew.workers().stream()
                .filter(worker -> worker.state() == WorkerState.QUEUED).map(CrewWorker::name).toList()));
        Duration timeout = crewTimeout(crew);
        if (crew.workers().size() > 1 || timeout.compareTo(settings.workerTimeout()) < 0) {
            crewDeadlines.put(crew.id(), timers.schedule(() -> expireCrew(crew.id()),
                    timeout.toMillis(), TimeUnit.MILLISECONDS));
        }
        publishLive(crew, CrewLiveCardEvent.Phase.STARTED, CardState.WORKING,
                Optional.of("Crew started with " + crew.workers().size() + " workers. Notes and worker updates go here."));
    }

    private Duration crewTimeout(Crew crew) {
        int depth = maxChainDepth(crew);
        int workers = crew.workers().size();
        int slots = Math.max(1, concurrency);
        int waves = Math.max(depth, (workers + slots - 1) / slots);
        Duration cap = settings.maxDuration();
        long perWorkerMillis = settings.workerTimeout().toMillis();
        if (perWorkerMillis <= 0) {
            return cap;
        }
        long capMillis = cap.toMillis();
        long totalMillis = perWorkerMillis > capMillis / waves ? capMillis : perWorkerMillis * waves;
        return Duration.ofMillis(Math.min(totalMillis, capMillis));
    }

    private static int maxChainDepth(Crew crew) {
        Map<String, List<String>> deps = new HashMap<>();
        for (CrewWorker worker : crew.workers()) {
            deps.put(worker.name(), worker.after());
        }
        Map<String, Integer> depths = new HashMap<>();
        int max = 1;
        for (CrewWorker worker : crew.workers()) {
            max = Math.max(max, chainDepth(worker.name(), deps, depths));
        }
        return max;
    }

    private static int chainDepth(String name, Map<String, List<String>> deps, Map<String, Integer> depths) {
        Integer known = depths.get(name);
        if (known != null) {
            return known;
        }
        int childMax = 0;
        for (String dep : deps.getOrDefault(name, List.of())) {
            if (deps.containsKey(dep)) {
                childMax = Math.max(childMax, chainDepth(dep, deps, depths));
            }
        }
        int depth = 1 + childMax;
        depths.put(name, depth);
        return depth;
    }

    private CrewTracing.Run traceOf(String crewId) {
        return traces.getOrDefault(crewId, CrewTracing.Run.NONE);
    }

    private void finish(Crew crew, String outcome, Instant at) {
        Duration took = Duration.between(crew.createdAt(), at);
        meters.crewFinished(outcome, took);
        Log.debugf("Crew finished crew=%s outcome=%s duration=%dms done=%d failed=%d timeout=%d "
                + "cancelled=%d interrupted=%d", crew.id(), outcome,
                took.toMillis(),
                count(crew, WorkerState.DONE), count(crew, WorkerState.FAILED), count(crew, WorkerState.TIMEOUT),
                count(crew, WorkerState.CANCELLED), count(crew, WorkerState.INTERRUPTED));
        ActivityRecorder.recordSafely(activityLog, new ActivityEntry(at, ActivityKind.CREW, crew.id(), outcome,
                took.toMillis(), crew.origin() == null ? null : crew.origin().providerId(),
                CrewSessionId.of(crew.id())));
    }

    private void meterWorker(Instant startedAt, WorkerState outcome, Instant at) {
        String name = workerOutcome(outcome);
        if (startedAt == null) {
            meters.crewWorkerFinished(name);
        } else {
            meters.crewWorkerFinished(name, Duration.between(startedAt, at));
        }
    }

    private static String workerOutcome(WorkerState state) {
        return switch (state) {
            case DONE -> AgentMeters.WORKER_DONE;
            case FAILED -> AgentMeters.WORKER_FAILED;
            case TIMEOUT -> AgentMeters.WORKER_TIMEOUT;
            case CANCELLED -> AgentMeters.WORKER_CANCELLED;
            case INTERRUPTED -> AgentMeters.WORKER_INTERRUPTED;
            case QUEUED, RUNNING -> throw new IllegalArgumentException("Not a final worker state: " + state);
        };
    }

    private static String outcomeOf(Crew crew) {
        long done = count(crew, WorkerState.DONE);
        if (done == crew.workers().size()) {
            return AgentMeters.CREW_DONE;
        }
        return done > 0 ? AgentMeters.CREW_PARTIAL : AgentMeters.CREW_FAILED;
    }

    private static List<CrewWorker> unfinished(Crew crew) {
        return crew.workers().stream().filter(worker -> !worker.state().isFinished()).toList();
    }

    private static long count(Crew crew, WorkerState state) {
        return crew.workers().stream().filter(worker -> worker.state() == state).count();
    }

    private void close(Crew crew, boolean cancelled) {
        if (crew == null) {
            return;
        }
        if (settings.onFinish() != SpecialistsConfig.OnFinish.REPLY) {
            notice(crew);
            return;
        }
        try {
            executor.execute(() -> reply(crew, cancelled));
        } catch (RuntimeException failure) {
            Log.warnf("Crew %s reply could not be started (%s)", crew.id(), failure.getClass().getSimpleName());
            notice(crew);
        }
    }

    /** The combined reply, or null when it failed, took too long or this thread was interrupted. */
    private String synthesizeInTime(Crew crew, boolean cancelled) {
        CompletableFuture<String> call = CompletableFuture.supplyAsync(() -> synthesize(crew, cancelled), executor);
        try {
            return call.get(settings.replyTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException failure) {
            call.cancel(true);
            Log.warnf("Crew reply failed crew=%s error=timeout", crew.id());
        } catch (ExecutionException failure) {
            Log.warnf("Crew reply failed crew=%s error=%s", crew.id(), failure.getCause().getClass().getSimpleName());
        } catch (InterruptedException failure) {
            call.cancel(true);
            Thread.currentThread().interrupt();
            Log.warnf("Crew reply failed crew=%s error=interrupted", crew.id());
        }
        return null;
    }

    private void reply(Crew crew, boolean cancelled) {
        Log.infof("Crew reply started crew=%s", crew.id());
        String answer = null;
        try {
            answer = synthesizeInTime(crew, cancelled);
        } catch (RuntimeException failure) {
            Log.warnf("Crew reply failed crew=%s error=%s", crew.id(), failure.getClass().getSimpleName());
        } finally {
            clearCancellationInterrupt();
        }
        String clean = answer == null || answer.isBlank() ? null : redactor.apply(answer.strip());
        if (!recordReply(crew, clean)) {
            return;
        }
        if (clean == null) {
            Log.infof("Crew reply fell back to the notice crew=%s", crew.id());
            notice(crew);
            return;
        }
        if (!crew.origin().hasChat()) {
            deliverToOriginConversation(crew, clean);
            Log.infof("Crew reply delivered crew=%s", crew.id());
            return;
        }
        sendReplyCard(crew, clean);
        Log.infof("Crew reply delivered crew=%s", crew.id());
    }

    private String synthesize(Crew crew, boolean cancelled) {
        MDC.put(CREW_MDC, crew.id());
        try {
            return synthesis.run(CrewResultFrame.prompt(crew, cancelled));
        } finally {
            MDC.remove(CREW_MDC);
        }
    }

    private static int totalRuns(Crew crew) {
        return crew.workers().stream().mapToInt(worker -> 1 + worker.retries()).sum();
    }

    /** A retry reopens the same board and increments its run count, even if the previous reply is still pending. */
    private synchronized boolean recordReply(Crew attempt, String summary) {
        Crew current = store.find(attempt.id()).orElse(null);
        if (current != null && totalRuns(current) != totalRuns(attempt)) {
            return false;
        }
        if (current != null && summary != null) {
            saveQuietly(current.withSummary(bounded(summary, settings.maxResultChars())));
        }
        return true;
    }

    private synchronized void acknowledgeRecovery(String id) {
        store.find(id).filter(Crew::settled).filter(crew -> !crew.notified())
                .ifPresent(crew -> saveQuietly(crew.markNotified()));
    }

    private void notice(Crew crew) {
        Runnable delivered = crew.notified() ? () -> {
        } : () -> acknowledgeRecovery(crew.id());
        try {
            if (!crew.origin().hasChat()) {
                deliverToOriginConversation(crew, CrewCards.plainText(CrewCards.finished(crew)));
                delivered.run();
                return;
            }
            notices.accept(
                    new MessageCardReadyEvent(crew.origin().messages(), crew.origin().providerId(), crew.origin().chatId(),
                            CrewCards.finished(crew), delivered));
        } catch (RuntimeException failure) {
            Log.warnf("Crew %s message was not sent (%s)", crew.id(), failure.getClass().getSimpleName());
        }
    }

    private void publishLive(Crew crew, CrewLiveCardEvent.Phase phase, CardState state, Optional<String> threadLine) {
        if (!crew.origin().hasChat()) {
            return;
        }
        try {
            liveCards.accept(new CrewLiveCardEvent(crew.origin().providerId(), crew.origin().chatId(), crew.id(),
                    CrewCards.channel(crew, state), phase, threadLine));
        } catch (RuntimeException failure) {
            Log.warnf("Crew %s live card was not sent (%s)", crew.id(), failure.getClass().getSimpleName());
        }
    }

    private static CardState settledCardState(Crew crew) {
        long done = count(crew, WorkerState.DONE);
        return done == crew.workers().size() ? CardState.DONE : CardState.FAILED;
    }

    private void sendReplyCard(Crew crew, String summary) {
        try {
            notices.accept(
                    new MessageCardReadyEvent(crew.origin().messages(), crew.origin().providerId(), crew.origin().chatId(),
                            CrewCards.finished(crew, summary)));
        } catch (RuntimeException failure) {
            Log.warnf("Crew %s message was not sent (%s)", crew.id(), failure.getClass().getSimpleName());
        }
    }

    private void deliverToOriginConversation(Crew crew, String text) {
        if (originDelivery == null) {
            return;
        }
        String memoryId = crew.origin().memoryId();
        if (memoryId == null) {
            return;
        }
        originDelivery.appendAssistant(memoryId, text);
    }

    private void prune() {
        store.list().stream().filter(Crew::settled).skip(settings.retention())
                .forEach(crew -> store.delete(crew.id()));
    }

    private void saveQuietly(Crew crew) {
        try {
            store.save(crew);
        } catch (SpecialistProblem failure) {
            Log.warnf("Crew %s state is only held in memory: %s", crew.id(), failure.getMessage());
        }
    }

    private String bounded(String output, int limit) {
        if (output == null) {
            return "";
        }
        String clean = redactor.apply(output);
        if (clean.length() <= limit) {
            return clean;
        }
        int end = limit - TRUNCATED.length();
        if (end <= 0) {
            return clean.substring(0, limit);
        }
        if (Character.isHighSurrogate(clean.charAt(end - 1))) {
            end--;
        }
        return clean.substring(0, end) + TRUNCATED;
    }

    void validate(String title, List<CrewTask> tasks) {
        validatePlan(title, tasks, settings.maxWorkers(), settings.maxDepth(), permitted, redactor);
    }

    static void validatePlan(String title, List<CrewTask> tasks, int maxWorkers, int maxDepth,
            List<SpecialistsConfig.Tier> permitted, UnaryOperator<String> redactor) {
        if (title == null || title.isBlank() || title.strip().length() > MAX_TITLE) {
            throw SpecialistProblem.invalid("The title must be 1 to " + MAX_TITLE + " characters.");
        }
        if (tasks == null || tasks.isEmpty() || tasks.size() > maxWorkers) {
            throw SpecialistProblem.invalid("A crew takes 1 to " + maxWorkers + " tasks.");
        }
        Set<String> names = new HashSet<>();
        for (CrewTask task : tasks) {
            if (task == null || task.name() == null || !NAME.matcher(task.name()).matches()) {
                throw SpecialistProblem.invalid("Each task name must match " + NAME.pattern() + ".");
            }
            if (!names.add(task.name())) {
                throw SpecialistProblem.invalid("Task names must be unique.");
            }
            if (task.brief() == null || task.brief().isBlank() || task.brief().strip().length() > MAX_BRIEF) {
                throw SpecialistProblem.invalid("Each brief must be 1 to " + MAX_BRIEF + " characters.");
            }
            CrewAccess.parse(task.access());
            String roleId = specialistOf(task);
            if (roleId != null && !SpecialistDefinition.validId(roleId)) {
                throw SpecialistProblem.invalid("Each specialist id must match [a-z][a-z0-9-]{0,31}.");
            }
            if (hasModel(task) || roleId == null) {
                SpecialistsConfig.Tier.requirePermitted(permitted, modelOf(task));
            }
            CrewGrant grant = grantOf(task);
            if (grant.tools().size() > MAX_TOOLS
                    || grant.tools().stream().anyMatch(name -> !TOOL_NAME.matcher(name).matches())) {
                throw SpecialistProblem.invalid("The tools of a task are at most " + MAX_TOOLS
                        + " tool names, each matching " + TOOL_NAME.pattern() + ".");
            }
            if (task.memory() != null && task.memory().stream().anyMatch(slice -> MemorySlice.parse(slice).isEmpty())) {
                throw SpecialistProblem.invalid("The memory of a task lists only "
                        + Arrays.stream(MemorySlice.values()).map(MemorySlice::word).collect(Collectors.joining(", "))
                        + ".");
            }
        }
        if (looksSecret(title, redactor) || tasks.stream().anyMatch(task -> looksSecret(task.brief(), redactor))) {
            throw SpecialistProblem.invalid("Crew titles and briefs must not contain credentials.");
        }
        validateDependencies(tasks, names, Math.clamp(maxDepth, 1, MAX_DEPTH));
    }

    private static void validateDependencies(List<CrewTask> tasks, Set<String> names, int limit) {
        Map<String, List<String>> graph = new HashMap<>();
        for (CrewTask task : tasks) {
            List<String> after = afterOf(task);
            for (String dep : task.after() == null ? List.<String> of() : task.after()) {
                if (dep == null || !names.contains(dep)) {
                    throw SpecialistProblem.invalid("Task '" + task.name() + "' depends on unknown task '"
                            + dep + "'.");
                }
                if (dep.equals(task.name())) {
                    throw SpecialistProblem.invalid("Task '" + task.name() + "' cannot depend on itself.");
                }
            }
            graph.put(task.name(), after);
        }
        Map<String, Integer> visit = new HashMap<>();
        Map<String, Integer> depths = new HashMap<>();
        int maxDepth = 1;
        for (CrewTask task : tasks) {
            maxDepth = Math.max(maxDepth, measureDepth(task.name(), graph, visit, depths));
        }
        if (maxDepth > limit) {
            throw SpecialistProblem.invalid("Task dependency depth " + maxDepth + " exceeds the limit of "
                    + limit + ".");
        }
    }

    private static int measureDepth(String name, Map<String, List<String>> graph, Map<String, Integer> visit,
            Map<String, Integer> depths) {
        Integer state = visit.get(name);
        if (Integer.valueOf(1).equals(state)) {
            throw SpecialistProblem.invalid("Task dependencies must not contain a cycle.");
        }
        if (Integer.valueOf(2).equals(state)) {
            return depths.get(name);
        }
        visit.put(name, 1);
        int childMax = 0;
        for (String dep : graph.getOrDefault(name, List.of())) {
            childMax = Math.max(childMax, measureDepth(dep, graph, visit, depths));
        }
        visit.put(name, 2);
        int depth = 1 + childMax;
        depths.put(name, depth);
        return depth;
    }

    static List<String> afterOf(CrewTask task) {
        return task.after() == null ? List.of() : task.after().stream().distinct().toList();
    }

    record ResolvedRole(String specialist, SpecialistsConfig.Tier model, List<String> tools) {

        CrewGrant grant(CrewTask task) {
            return tools.isEmpty() ? grantOf(task) : new CrewGrant(CrewAccess.READ, tools, memoryOf(task));
        }
    }

    static ResolvedRole resolveTaskRole(CrewTask task, SpecialistCatalog catalog,
            List<SpecialistsConfig.Tier> permitted, ToolAccessRegistry toolAccess) {
        String roleId = specialistOf(task);
        if (roleId == null) {
            SpecialistsConfig.Tier tier = modelOf(task);
            SpecialistsConfig.Tier.requirePermitted(permitted, tier);
            return new ResolvedRole(null, tier, List.of());
        }
        if (catalog == null) {
            throw new SpecialistProblem(409, "Choose specialists that exist and are enabled.");
        }
        SpecialistDefinition role = catalog.resolveEnabled(roleId);
        List<String> roleTools = catalog.toolsOf(roleId);
        requireReadToolsAvailable(roleId, roleTools, toolAccess);
        SpecialistsConfig.Tier tier = hasModel(task) ? modelOf(task) : role.model();
        SpecialistsConfig.Tier.requirePermitted(permitted, tier);
        return new ResolvedRole(role.id(), tier, roleTools);
    }

    private static void requireReadToolsAvailable(String roleId, List<String> roleTools,
            ToolAccessRegistry toolAccess) {
        for (String tool : roleTools) {
            ToolAccessEntry entry = toolAccess == null ? null : toolAccess.entry(tool).orElse(null);
            if (entry == null) {
                throw new SpecialistProblem(409,
                        "Role '" + roleId + "' needs tool '" + tool + "', which is not available in this distribution.");
            }
            if (entry.accessClass() != AccessClass.READ || entry.egress().possible() || entry.outlivesTheTurn()) {
                throw new SpecialistProblem(409,
                        "Role '" + roleId + "' lists tool '" + tool + "', which is not a read-only tool that stays in.");
            }
        }
    }

    static boolean hasModel(CrewTask task) {
        return task.model() != null && !task.model().isBlank();
    }

    static String specialistOf(CrewTask task) {
        return task.specialist() == null || task.specialist().isBlank() ? null : task.specialist().strip();
    }

    static SpecialistsConfig.Tier modelOf(CrewTask task) {
        return !hasModel(task) ? SpecialistsConfig.Tier.DEFAULT : SpecialistsConfig.Tier.parse(task.model());
    }

    static CrewGrant grantOf(CrewTask task) {
        List<String> tools = task.tools() == null ? List.of()
                : task.tools().stream().map(name -> name == null ? "" : name.strip()).distinct().toList();
        return new CrewGrant(CrewAccess.parse(task.access()), tools, memoryOf(task));
    }

    private static Set<MemorySlice> memoryOf(CrewTask task) {
        return task.memory() == null ? Set.of()
                : task.memory().stream().map(MemorySlice::parse).flatMap(Optional::stream)
                        .collect(Collectors.toUnmodifiableSet());
    }

    static boolean looksSecret(String text, UnaryOperator<String> redactor) {
        return !text.equals(redactor.apply(text)) || text.contains("PRIVATE KEY-----");
    }

    private String newId() {
        byte[] bytes = new byte[8];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private synchronized boolean alreadyEnded(Job job) {
        return job.settled || stopping;
    }

    /**
     * One worker thread. {@code settled}, {@code halted}, {@code toolCalls} and {@code thread} are guarded by the
     * service's monitor. It is the model budget of its turn: a settled, halted, or stopping worker is refused its
     * next model call.
     */
    private final class Job implements ModelScope.Budget {

        private final String crewId;
        private final String name;
        private final String prompt;
        private final CrewOrigin origin;
        private final Instant startedAt;
        private final SpecialistsConfig.Tier model;
        private final CrewTracing.Run trace;
        private final CrewWorktree worktree;
        private final String specialist;
        private boolean holds;
        private boolean settled;
        private boolean halted;
        private int toolCalls;
        private Thread thread;
        private ScheduledFuture<?> deadline;
        private long remainingTimeoutMillis;
        private Instant deadlineArmedAt;

        private Job(String crewId, String name, String prompt, CrewOrigin origin, Instant startedAt,
                SpecialistsConfig.Tier model, CrewTracing.Run trace, CrewWorktree worktree, String specialist) {
            this.worktree = worktree;
            this.specialist = specialist;
            this.crewId = crewId;
            this.name = name;
            this.prompt = prompt;
            this.origin = origin;
            this.startedAt = startedAt;
            this.model = model;
            this.trace = trace;
        }

        @Override
        public boolean exhausted() {
            synchronized (CrewService.this) {
                return settled || halted || stopping;
            }
        }

        @Override
        public void spent(int tokens) {
            CrewService.this.spend(this, tokens);
        }

        private boolean attach() {
            synchronized (CrewService.this) {
                if (settled || stopping) {
                    return false;
                }
                thread = Thread.currentThread();
                return true;
            }
        }

        private void interrupt() {
            if (thread != null) {
                thread.interrupt();
            }
        }

        private void cancelDeadline() {
            if (deadline != null) {
                deadline.cancel(false);
            }
        }

        private void abandon() {
            settled = true;
            cancelDeadline();
            interrupt();
        }
    }

    /** Asks the owner a question from a running crew worker and blocks until answered, refused, or timed out. */
    public String askOwner(String conversationId, String question, List<String> options) {
        if (!ConversationId.isCrew(conversationId)) {
            return "Not run: askOwner is only available inside a crew worker.";
        }
        if (question == null || question.isBlank()) {
            return "Error: question must not be blank.";
        }
        String cleanQuestion = capPlainText(question.strip(), MAX_QUESTION_CHARS);
        List<String> cleanOptions = cleanOptions(options);
        if (cleanOptions == null) {
            return "Error: at most " + MAX_QUESTION_OPTIONS + " options are allowed.";
        }
        String crewId = ConversationId.crewId(conversationId);
        String workerName = ConversationId.crewWorker(conversationId);
        PendingQuestion pq;
        CrewOrigin origin;
        boolean hasChat;
        Job job;
        synchronized (this) {
            job = jobOf(crewId, workerName);
            if (job == null || job.settled || job.halted || stopping) {
                return STOPPED;
            }
            Crew crew = running.get(crewId);
            if (crew == null) {
                return STOPPED;
            }
            CrewWorker worker = findWorkerOrNull(crew, workerName);
            if (worker == null) {
                return STOPPED;
            }
            boolean hasOpen = worker.questions().stream().anyMatch(q -> q.state() == QuestionState.PENDING)
                    || pendingQuestions.values().stream()
                            .anyMatch(item -> item.crewId.equals(crewId) && item.workerName.equals(workerName));
            if (hasOpen) {
                return "Error: another question is already waiting for an answer.";
            }
            if (worker.questions().size() >= settings.maxQuestions()) {
                return "Not run: this worker already reached the limit of " + settings.maxQuestions()
                        + " questions.";
            }
            pauseDeadline(job);
            var now = clock.instant();
            CrewQuestion created = new CrewQuestion(newId(), cleanQuestion, cleanOptions, QuestionState.PENDING, now,
                    null, null, null, crew.origin() == null ? null : crew.origin().providerId(), null, null);
            Crew updated = crew.update(workerName, target -> target.withQuestion(created));
            running.put(crewId, updated);
            saveQuietly(updated);
            MessageCard card = CrewCards.question(updated, worker, created);
            pq = new PendingQuestion(created.id(), crewId, workerName, cleanOptions, card);
            pendingQuestions.put(created.id(), pq);
            long askTimeoutMillis = Math.max(1L, settings.askTimeout().toMillis());
            pq.timeout = timers.schedule(() -> expireQuestion(created.id()), askTimeoutMillis, TimeUnit.MILLISECONDS);
            origin = updated.origin();
            hasChat = origin != null && origin.hasChat();
        }
        if (hasChat) {
            boolean stillPending;
            synchronized (this) {
                PendingQuestion current = pendingQuestions.get(pq.questionId);
                stillPending = current != null && !current.resolved;
            }
            if (stillPending) {
                try {
                    questionPrompts.accept(new CrewQuestionPromptEvent(origin.providerId(), origin.chatId(), crewId,
                            pq.questionId, pq.promptCard));
                } catch (RuntimeException failure) {
                    Log.warnf("Crew %s question prompt failed (%s)", crewId, failure.getClass().getSimpleName());
                }
            }
        }
        try {
            return pq.future.get();
        } catch (InterruptedException interrupted) {
            if (!alreadyEnded(job)) {
                Thread.currentThread().interrupt();
            }
            return STOPPED;
        } catch (ExecutionException failed) {
            return STOPPED;
        }
    }

    /** Records the platform message reference for a delivered worker question card. */
    public void recordQuestionMessageRef(String questionId, String providerId, String chatId, String messageRef) {
        if (questionId == null || providerId == null || chatId == null || messageRef == null) {
            return;
        }
        synchronized (this) {
            PendingQuestion pending = pendingQuestions.get(questionId);
            if (pending != null && !pending.resolved) {
                MessageRefKey key = new MessageRefKey(providerId, chatId, messageRef);
                if (pending.messageRef != null && !pending.messageRef.equals(key)) {
                    questionsByMessageRef.remove(pending.messageRef, questionId);
                }
                pending.messageRef = key;
                questionsByMessageRef.put(key, questionId);
            }
            updateQuestionOnBoard(questionId, question -> question.withMessageRef(providerId, chatId, messageRef));
        }
    }

    /** Answers a waiting worker question using compare-and-set. */
    public CrewInteraction.Outcome answerQuestion(String questionId, String answer, String actor) {
        if (questionId == null || questionId.isBlank()) {
            return new CrewInteraction.Outcome(false, false, "Question id must not be blank.");
        }
        if (answer == null || answer.isBlank()) {
            return new CrewInteraction.Outcome(false, false, "Answer must not be blank.");
        }
        CrewQuestionSettledEvent settledEvent = null;
        Crew expiredCrew = null;
        CrewInteraction.Outcome outcome;
        synchronized (this) {
            PendingQuestion pq = pendingQuestions.get(questionId);
            if (pq == null || pq.resolved) {
                boolean exists = questionExists(questionId);
                String message = exists
                        ? "Question " + questionId + " is already closed."
                        : "Question " + questionId + " was not found.";
                return new CrewInteraction.Outcome(false, false, message);
            }
            pq.resolved = true;
            pendingQuestions.remove(questionId);
            clearMessageRef(pq);
            if (pq.timeout != null) {
                pq.timeout.cancel(false);
            }
            var now = clock.instant();
            String stripped = answer.strip();
            if (looksSecret(stripped, redactor)) {
                updateQuestionInRunning(pq.crewId, pq.workerName, pq.questionId,
                        q -> q.settled(QuestionState.REFUSED, now, null, actor));
                expiredCrew = resumeDeadline(pq.crewId, pq.workerName);
                pq.future.complete(QUESTION_SECRET_REFUSED_RETURN);
                settledEvent = new CrewQuestionSettledEvent(pq.questionId,
                        CrewCards.questionSettled(pq.promptCard, CardState.FAILED,
                                "Answer refused (looked like a secret)."));
                outcome = new CrewInteraction.Outcome(false, true, OWNER_SECRET_REFUSED_NOTICE);
            } else {
                String cleanAnswer = bounded(stripped, settings.maxResultChars());
                updateQuestionInRunning(pq.crewId, pq.workerName, pq.questionId,
                        q -> q.settled(QuestionState.ANSWERED, now, cleanAnswer, actor));
                expiredCrew = resumeDeadline(pq.crewId, pq.workerName);
                pq.future.complete("Owner's answer: " + cleanAnswer);
                settledEvent = new CrewQuestionSettledEvent(pq.questionId,
                        CrewCards.questionSettled(pq.promptCard, CardState.DONE, "Answered by the owner."));
                outcome = new CrewInteraction.Outcome(true, false, "Answered question " + pq.questionId + ".");
            }
        }
        if (settledEvent != null) {
            publishQuestionSettled(List.of(settledEvent));
        }
        close(expiredCrew, false);
        return outcome;
    }

    /** Answers a waiting worker question by option index using compare-and-set. */
    public CrewInteraction.Outcome answerQuestionOption(String questionId, int optionIndex, String actor) {
        String chosen;
        synchronized (this) {
            PendingQuestion pq = pendingQuestions.get(questionId);
            if (pq == null || pq.resolved) {
                boolean exists = questionExists(questionId);
                String message = exists
                        ? "Question " + questionId + " is already closed."
                        : "Question " + questionId + " was not found.";
                return new CrewInteraction.Outcome(false, false, message);
            }
            if (optionIndex < 0 || optionIndex >= pq.options.size()) {
                return new CrewInteraction.Outcome(false, false, "Invalid option for question " + questionId + ".");
            }
            chosen = pq.options.get(optionIndex);
        }
        return answerQuestion(questionId, chosen, actor);
    }

    /** Answers a question identified by the provider message being replied to, or empty if unrelated. */
    public Optional<CrewInteraction.Outcome> answerQuestionByMessageRef(String providerId, String chatId,
            String messageRef, String answer, String actor) {
        if (providerId == null || chatId == null || messageRef == null) {
            return Optional.empty();
        }
        String questionId;
        synchronized (this) {
            questionId = findQuestionIdByMessageRef(providerId, chatId, messageRef);
        }
        if (questionId == null) {
            return Optional.empty();
        }
        return Optional.of(answerQuestion(questionId, answer, actor));
    }

    /** Answers the question of {@code crewId} when exactly one is waiting, or empty. */
    public Optional<CrewInteraction.Outcome> answerOnlyPendingQuestion(String crewId, String answer, String actor) {
        List<String> waiting;
        synchronized (this) {
            waiting = pendingQuestions.values().stream()
                    .filter(question -> !question.resolved && question.crewId.equals(crewId))
                    .map(question -> question.questionId)
                    .toList();
        }
        return waiting.size() == 1
                ? Optional.of(answerQuestion(waiting.getFirst(), answer, actor))
                : Optional.empty();
    }

    /** Adds a note to a specific worker or to all active workers of a crew. */
    public String addNote(String crewId, String workerName, String note, String actor) {
        return addNote(crewId, workerName, note, actor, false);
    }

    /** The same for a note written after reading content from outside or not, which the worker is told. */
    String addNote(String crewId, String workerName, String note, String actor, boolean readOutside) {
        String clean = noted(validateNoteText(note), readOutside);
        synchronized (this) {
            Crew crew = crewId == null ? null : running.getOrDefault(crewId, waiting.get(crewId));
            if (crew == null) {
                status(crewId);
                throw SpecialistProblem.invalid("Crew " + crewId + " has already finished.");
            }
            List<CrewWorker> targets;
            if (workerName != null && !workerName.isBlank()) {
                CrewWorker single = findWorker(crew, workerName.strip());
                if (single.state().isFinished()) {
                    throw SpecialistProblem.invalid("Worker '" + single.name() + "' is already "
                            + single.state() + ".");
                }
                targets = List.of(single);
            } else {
                targets = crew.workers().stream().filter(w -> !w.state().isFinished()).toList();
                if (targets.isEmpty()) {
                    throw SpecialistProblem.invalid("Crew " + crewId + " has no active workers.");
                }
            }
            for (CrewWorker target : targets) {
                if (target.notes().size() >= CrewWorker.MAX_NOTES) {
                    throw SpecialistProblem.invalid("Worker '" + target.name() + "' already has "
                            + CrewWorker.MAX_NOTES + " notes.");
                }
            }
            var now = clock.instant();
            Crew updated = crew;
            for (CrewWorker target : targets) {
                CrewNote created = new CrewNote(newId(), clean, NoteStatus.QUEUED, now, null, actor);
                updated = updated.update(target.name(), w -> w.withNote(created));
            }
            if (running.containsKey(crewId)) {
                running.put(crewId, updated);
            } else {
                waiting.put(crewId, updated);
            }
            saveQuietly(updated);
            String targetDesc = targets.size() == 1 ? "worker " + targets.getFirst().name()
                    : targets.size() + " worker(s)";
            return "Queued note for " + targetDesc + " in crew " + crewId + ".";
        }
    }

    private static String noted(String text, boolean readOutside) {
        return readOutside ? OutsideMarks.onHandover(text) : text;
    }

    /** Whether the model was last shown content from outside in this conversation. */
    boolean readOutside(String conversation) {
        return turn.readOutside(conversation);
    }

    /** Handles {@code /note <crew> [worker] <text>}, matching {@code worker} against the crew's workers. */
    public CrewInteraction.Outcome addNoteCommand(String crewId, String bodyAfterCrewId, String actor) {
        if (crewId == null || crewId.isBlank() || bodyAfterCrewId == null || bodyAfterCrewId.isBlank()) {
            return new CrewInteraction.Outcome(false, false, "Usage: /note <crew id> [worker] <text>.");
        }
        String trimmed = bodyAfterCrewId.strip();
        String workerName = null;
        String noteText = trimmed;
        synchronized (this) {
            Crew crew = running.getOrDefault(crewId, waiting.get(crewId));
            if (crew != null) {
                int split = firstWhitespaceIndex(trimmed);
                if (split > 0) {
                    String firstToken = trimmed.substring(0, split);
                    String rest = trimmed.substring(split).stripLeading();
                    boolean isWorker = crew.workers().stream().anyMatch(w -> w.name().equals(firstToken));
                    if (isWorker && !rest.isBlank()) {
                        workerName = firstToken;
                        noteText = rest;
                    }
                }
            }
        }
        try {
            return new CrewInteraction.Outcome(true, false, addNote(crewId, workerName, noteText, actor));
        } catch (SpecialistProblem failure) {
            return new CrewInteraction.Outcome(false, false, failure.getMessage());
        }
    }

    /** Atomically drains queued notes for a running worker at its next tool boundary. */
    public List<CrewNote> drainPendingNotes(String conversationId) {
        if (!ConversationId.isCrew(conversationId)) {
            return List.of();
        }
        String crewId = ConversationId.crewId(conversationId);
        String workerName = ConversationId.crewWorker(conversationId);
        synchronized (this) {
            Job job = jobOf(crewId, workerName);
            if (job == null || job.settled || job.halted || stopping) {
                return List.of();
            }
            Crew crew = running.get(crewId);
            if (crew == null) {
                return List.of();
            }
            CrewWorker worker = findWorkerOrNull(crew, workerName);
            if (worker == null) {
                return List.of();
            }
            List<CrewNote> pending = worker.notes().stream()
                    .filter(note -> note.status() == NoteStatus.QUEUED)
                    .toList();
            if (pending.isEmpty()) {
                return List.of();
            }
            var now = clock.instant();
            Crew updated = crew.update(workerName, target -> target.withDeliveredNotes(now));
            running.put(crewId, updated);
            saveQuietly(updated);
            return pending;
        }
    }

    private void expireQuestion(String questionId) {
        CrewQuestionSettledEvent settledEvent;
        Crew expiredCrew;
        synchronized (this) {
            PendingQuestion pq = pendingQuestions.remove(questionId);
            if (pq == null || pq.resolved) {
                return;
            }
            pq.resolved = true;
            clearMessageRef(pq);
            var now = clock.instant();
            updateQuestionInRunning(pq.crewId, pq.workerName, pq.questionId,
                    q -> q.settled(QuestionState.TIMEOUT, now, null, null));
            expiredCrew = resumeDeadline(pq.crewId, pq.workerName);
            pq.future.complete(QUESTION_TIMEOUT_RETURN);
            settledEvent = new CrewQuestionSettledEvent(pq.questionId,
                    CrewCards.questionSettled(pq.promptCard, CardState.FAILED, "Timed out without an answer."));
        }
        publishQuestionSettled(List.of(settledEvent));
        close(expiredCrew, false);
    }

    private List<CrewQuestionSettledEvent> cancelPendingQuestions(String crewId, String workerName, Instant now) {
        List<CrewQuestionSettledEvent> events = new ArrayList<>();
        Iterator<Map.Entry<String, PendingQuestion>> iterator = pendingQuestions.entrySet().iterator();
        while (iterator.hasNext()) {
            PendingQuestion pq = iterator.next().getValue();
            if (!pq.crewId.equals(crewId)) {
                continue;
            }
            if (workerName != null && !pq.workerName.equals(workerName)) {
                continue;
            }
            iterator.remove();
            if (pq.resolved) {
                continue;
            }
            pq.resolved = true;
            clearMessageRef(pq);
            if (pq.timeout != null) {
                pq.timeout.cancel(false);
            }
            updateQuestionInRunning(pq.crewId, pq.workerName, pq.questionId,
                    q -> q.settled(QuestionState.CANCELLED, now, null, null));
            pq.future.complete(STOPPED);
            events.add(new CrewQuestionSettledEvent(pq.questionId,
                    CrewCards.questionSettled(pq.promptCard, CardState.FAILED, QUESTION_STOPPED_LINE)));
        }
        return events;
    }

    private void clearMessageRef(PendingQuestion pq) {
        if (pq.messageRef != null) {
            questionsByMessageRef.remove(pq.messageRef, pq.questionId);
        }
    }

    private void publishQuestionSettled(List<CrewQuestionSettledEvent> events) {
        for (CrewQuestionSettledEvent event : events) {
            try {
                questionSettled.accept(event);
            } catch (RuntimeException failure) {
                Log.warnf("Crew question settle notice failed (%s)", failure.getClass().getSimpleName());
            }
        }
    }

    private void publishQuestionSettledAsync(List<CrewQuestionSettledEvent> events) {
        if (events.isEmpty()) {
            return;
        }
        try {
            executor.execute(() -> publishQuestionSettled(events));
        } catch (RuntimeException failure) {
            Log.warnf("Crew question settle async publish failed (%s)", failure.getClass().getSimpleName());
        }
    }

    private void pauseDeadline(Job job) {
        if (job.deadline != null) {
            job.deadline.cancel(false);
            job.deadline = null;
            if (job.deadlineArmedAt != null) {
                long elapsed = Math.max(0L, Duration.between(job.deadlineArmedAt, clock.instant()).toMillis());
                long remaining = job.remainingTimeoutMillis - elapsed;
                job.remainingTimeoutMillis = remaining <= 0L ? 0L : remaining;
            }
        }
    }

    private Crew resumeDeadline(String crewId, String workerName) {
        if (settings.workerTimeout().toMillis() <= 0) {
            return null;
        }
        Job job = jobOf(crewId, workerName);
        if (job == null || job.settled || job.halted || stopping) {
            return null;
        }
        if (job.remainingTimeoutMillis <= 0L) {
            Crew finished = settle(job, WorkerState.TIMEOUT, null, null);
            job.interrupt();
            return finished;
        }
        job.deadlineArmedAt = clock.instant();
        job.deadline = timers.schedule(() -> expire(job), job.remainingTimeoutMillis, TimeUnit.MILLISECONDS);
        return null;
    }

    private void updateQuestionInRunning(String crewId, String workerName, String questionId,
            UnaryOperator<CrewQuestion> change) {
        Crew crew = running.get(crewId);
        if (crew == null) {
            return;
        }
        Crew updated = crew.update(workerName, worker -> {
            for (CrewQuestion existing : worker.questions()) {
                if (existing.id().equals(questionId)) {
                    return worker.withQuestion(change.apply(existing));
                }
            }
            return worker;
        });
        running.put(crewId, updated);
        saveQuietly(updated);
    }

    private void updateQuestionOnBoard(String questionId, UnaryOperator<CrewQuestion> change) {
        for (Map.Entry<String, Crew> entry : running.entrySet()) {
            Crew updated = updateQuestionIfPresent(entry.getValue(), questionId, change);
            if (updated != null) {
                running.put(entry.getKey(), updated);
                saveQuietly(updated);
                return;
            }
        }
        for (Crew crew : store.list()) {
            Crew updated = updateQuestionIfPresent(crew, questionId, change);
            if (updated != null) {
                saveQuietly(updated);
                return;
            }
        }
    }

    private static Crew updateQuestionIfPresent(Crew crew, String questionId, UnaryOperator<CrewQuestion> change) {
        for (CrewWorker worker : crew.workers()) {
            for (CrewQuestion question : worker.questions()) {
                if (question.id().equals(questionId)) {
                    return crew.update(worker.name(), w -> w.withQuestion(change.apply(question)));
                }
            }
        }
        return null;
    }

    private boolean questionExists(String questionId) {
        for (Crew crew : running.values()) {
            if (hasQuestion(crew, questionId)) {
                return true;
            }
        }
        for (Crew crew : store.list()) {
            if (hasQuestion(crew, questionId)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasQuestion(Crew crew, String questionId) {
        return crew.workers().stream().anyMatch(w -> w.questions().stream().anyMatch(q -> q.id().equals(questionId)));
    }

    private String findQuestionIdByMessageRef(String providerId, String chatId, String messageRef) {
        String cached = questionsByMessageRef.get(new MessageRefKey(providerId, chatId, messageRef));
        if (cached != null) {
            return cached;
        }
        for (Crew crew : running.values()) {
            String found = findQuestionIdInCrew(crew, providerId, chatId, messageRef);
            if (found != null) {
                return found;
            }
        }
        for (Crew crew : store.list()) {
            String found = findQuestionIdInCrew(crew, providerId, chatId, messageRef);
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    private static String findQuestionIdInCrew(Crew crew, String providerId, String chatId, String messageRef) {
        String closedMatch = null;
        for (CrewWorker worker : crew.workers()) {
            for (CrewQuestion q : worker.questions()) {
                if (providerId.equals(q.providerId()) && chatId.equals(q.chatId())
                        && messageRef.equals(q.messageId())) {
                    if (q.state() == QuestionState.PENDING) {
                        return q.id();
                    }
                    closedMatch = q.id();
                }
            }
        }
        return closedMatch;
    }

    private static CrewWorker findWorker(Crew crew, String workerName) {
        CrewWorker worker = findWorkerOrNull(crew, workerName);
        if (worker == null) {
            throw SpecialistProblem.invalid("Worker '" + workerName + "' does not exist in crew " + crew.id() + ".");
        }
        return worker;
    }

    private static CrewWorker findWorkerOrNull(Crew crew, String workerName) {
        return crew.workers().stream().filter(w -> w.name().equals(workerName)).findFirst().orElse(null);
    }

    private String validateNoteText(String note) {
        if (note == null || note.isBlank() || note.strip().length() > MAX_NOTE_CHARS) {
            throw SpecialistProblem.invalid("The note must be 1 to " + MAX_NOTE_CHARS + " characters.");
        }
        String clean = note.strip();
        if (looksSecret(clean, redactor)) {
            throw SpecialistProblem.invalid("Notes must not contain credentials.");
        }
        return clean;
    }

    private String validateOptionalNote(String note) {
        if (note == null || note.isBlank()) {
            return null;
        }
        return validateNoteText(note);
    }

    private static String capPlainText(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        int end = maxChars;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }

    private static List<String> cleanOptions(List<String> options) {
        if (options == null || options.isEmpty()) {
            return List.of();
        }
        List<String> cleaned = new ArrayList<>();
        for (String option : options) {
            if (option != null && !option.isBlank()) {
                cleaned.add(capPlainText(option.strip(), MAX_OPTION_CHARS));
            }
        }
        if (cleaned.size() > MAX_QUESTION_OPTIONS) {
            return null;
        }
        return List.copyOf(cleaned);
    }

    private static int firstWhitespaceIndex(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isWhitespace(text.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    private static final class MissingRoleException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private MissingRoleException(String message) {
            super(message);
        }
    }

    private record MessageRefKey(String providerId, String chatId, String messageId) {
    }

    private static final class PendingQuestion {

        private final String questionId;
        private final String crewId;
        private final String workerName;
        private final List<String> options;
        private final MessageCard promptCard;
        private final CompletableFuture<String> future = new CompletableFuture<>();
        private ScheduledFuture<?> timeout;
        private MessageRefKey messageRef;
        private boolean resolved;

        private PendingQuestion(String questionId, String crewId, String workerName, List<String> options,
                MessageCard promptCard) {
            this.questionId = questionId;
            this.crewId = crewId;
            this.workerName = workerName;
            this.options = options;
            this.promptCard = promptCard;
        }
    }
}
