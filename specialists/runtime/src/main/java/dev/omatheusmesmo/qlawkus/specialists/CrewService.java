package dev.omatheusmesmo.qlawkus.specialists;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityRecorder;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.Principals;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CrewLiveCardEvent;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.CrewOutcomeSink;
import dev.omatheusmesmo.qlawkus.cognition.MemorySlice;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.logging.FailureChain;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.model.ModelProblems;
import dev.omatheusmesmo.qlawkus.model.ModelScope;
import dev.omatheusmesmo.qlawkus.model.ServedTier;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.model.WorkloadGuards;
import dev.omatheusmesmo.qlawkus.tool.ToolCallVeto;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceConfinement;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import io.quarkus.logging.Log;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Comparator;
import java.util.HexFormat;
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
import org.jboss.logging.MDC;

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
    private static final int MAX_DEPTH = 4;
    private static final int MAX_APPROVAL_SUMMARY = 500;
    private static final String CREW_TIMEOUT_ERROR = "crew duration limit reached (qlawkus.specialists.crew.max-duration)";
    private static final Pattern TOOL_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_.:-]{0,63}");
    private static final String TRUNCATED = "[truncated]";
    private static final String CREW_MDC = "crew";
    private static final List<SpecialistsConfig.Tier> DEFAULT_PERMITTED =
            List.of(SpecialistsConfig.Tier.DEFAULT, SpecialistsConfig.Tier.FALLBACK);
    private static final CrewSynthesisTurn NO_SYNTHESIS = prompt -> {
        throw new IllegalStateException("No synthesis turn is wired.");
    };
    private static final Consumer<WorkflowResultReadyEvent> NO_REPLIES = reply -> { };
    private static final Consumer<CrewLiveCardEvent> NO_LIVE = event -> { };
    static final String STOPPED = "Not run: this crew worker was cancelled or ran out of time. Stop calling tools "
            + "and end your reply now.";
    private static final String PROMPT = """
            You are a background worker in a crew, working alone on one task. Nobody is watching this turn and
            you cannot ask questions. A tool call that has to wait for the owner's approval has NOT run: do not
            retry it, and say in your reply what is waiting for approval. Reply with your findings only.
            """;

    private String workerPromptPrefix() {
        String workspaceLine = workspace == null ? ""
                : "\nWorkspace root: " + workspace
                        + ". Omit workdir in shell tools to run here rather than guessing a path.\n";
        return PROMPT + workspaceLine + "\nTask:\n";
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
    private final SecureRandom random = new SecureRandom();
    private final Set<Job> alive = new HashSet<>();
    private final Map<String, Crew> running = new LinkedHashMap<>();
    private final Map<String, Crew> waiting = new LinkedHashMap<>();
    private final Map<String, CrewTracing.Run> traces = new HashMap<>();
    private final Map<String, ScheduledFuture<?>> crewDeadlines = new HashMap<>();
    private boolean stopping;

    @Inject
    CrewService(SpecialistsConfig config, AgentConfig agent, WorkspaceConfinement workspace, CrewWorkerTurn turn,
            CrewSynthesisTurn synthesis, SecretRedactor redactor, Event<MessageCardReadyEvent> cards,
            Event<CrewLiveCardEvent> liveCards, Event<WorkflowResultReadyEvent> replies, WorkloadGuards workloads,
            AgentMeters meters, Instance<Tracer> tracer, CrewOriginDelivery originDelivery, ActivityLog activityLog) {
        this(config.crew(), new CrewStore(Path.of(agent.state().root(), "crews")), workspace.getWorkspacePath(),
                turn, synthesis,
                Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("crew-worker-", 0).factory()),
                cards::fireAsync, liveCards::fireAsync, replies::fireAsync, redactor::redact, Clock.systemUTC(),
                workloads.policy(WorkloadContext.CREW).maxConcurrent(), newTimers(), meters, config.allowedModels(),
                CrewTracing.of(tracer), originDelivery, activityLog);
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
            UnaryOperator<String> redactor, Clock clock, int bulkhead, ScheduledExecutorService timers,
            AgentMeters meters, List<SpecialistsConfig.Tier> permitted, CrewTracing tracing,
            CrewOriginDelivery originDelivery, ActivityLog activityLog) {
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

    /**
     * Tokens one worker in {@code crew} may spend on its own. Returns the configured positive share, or the
     * crew's {@code max-tokens} divided evenly across all workers in {@code crew} (including those waiting on
     * {@code after}), or {@code 0} when neither is set.
     */
    public long workerShare(Crew crew) {
        return workerShare(crew, settings.maxTokens(), settings.workerMaxTokens());
    }

    static long workerShare(Crew crew, long maxTokens, long workerMaxTokens) {
        if (workerMaxTokens > 0) {
            return workerMaxTokens;
        }
        if (maxTokens > 0 && crew != null && !crew.workers().isEmpty()) {
            return maxTokens / crew.workers().size();
        }
        return 0;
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
        validate(title, tasks);
        boolean starts = running.size() < settings.maxActive();
        if (!starts && waiting.size() >= settings.maxQueued()) {
            throw new SpecialistProblem(409, "Too many crews: " + running.size() + " running and " + waiting.size()
                    + " queued. Wait for one to finish or cancel one first.");
        }
        var now = clock.instant();
        String suffix = inputsFrame == null || inputsFrame.isEmpty() ? "" : "\n\n" + inputsFrame;
        Crew crew = new Crew(newId(), title.strip(), Principals.OWNER, now, origin, false,
                tasks.stream().map(task -> CrewWorker.queued(task.name(), task.brief() + suffix, grantOf(task),
                        modelOf(task), afterOf(task), task.requiresSuccess(), now)).toList(),
                0, null, request == null || request.isBlank() ? null : bounded(request, MAX_REQUEST), null);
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
        return alive.stream().filter(job -> job.crewId.equals(crewId) && job.name.equals(name)).findFirst()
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

    public synchronized List<Crew> list() {
        return store.list();
    }

    synchronized boolean isActive(String id) {
        return id != null && (running.containsKey(id) || waiting.containsKey(id));
    }

    /** Cancels what has not finished. A crew that is already over is returned as it is. */
    public Crew cancel(String id) {
        Crew cancelled;
        synchronized (this) {
            Crew crew = id == null ? null : running.getOrDefault(id, waiting.get(id));
            if (crew == null) {
                return status(id);
            }
            var now = clock.instant();
            List<CrewWorker> unfinished = unfinished(crew);
            Crew closed = crew.update(worker -> worker.state().isFinished() ? worker
                    : worker.finished(WorkerState.CANCELLED, now, null, null));
            unfinished.forEach(worker -> meterWorker(worker.startedAt(), WorkerState.CANCELLED, now));
            CrewTracing.Run trace = traceOf(id);
            unfinished.forEach(worker -> trace.workerEnded(worker.name(), AgentMeters.WORKER_CANCELLED, false));
            trace.event("cancelled");
            alive.stream().filter(job -> job.crewId.equals(id)).forEach(Job::abandon);
            cancelled = conclude(closed, AgentMeters.CREW_CANCELLED);
        }
        close(cancelled, true);
        return cancelled;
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
        synchronized (this) {
            List<Crew> unfinished = new ArrayList<>();
            for (Crew crew : store.list()) {
                if (running.containsKey(crew.id()) || waiting.containsKey(crew.id())) {
                    continue;
                }
                if (crew.settled()) {
                    if (!crew.notified()) {
                        Crew closed = crew.markNotified();
                        store.save(closed);
                        recovered.add(closed);
                    }
                    continue;
                }
                unfinished.add(crew);
            }
            unfinished.sort(Comparator.comparing(Crew::createdAt));
            if (settings.resumeOnStart()) {
                resume(unfinished, recovered);
            } else {
                unfinished.forEach(crew -> cancelUnfinished(crew, recovered));
            }
            prune();
            dispatch();
        }
        recovered.forEach(this::notice);
    }

    private void cancelUnfinished(Crew crew, List<Crew> recovered) {
        var now = clock.instant();
        List<CrewWorker> unfinished = unfinished(crew);
        unfinished.forEach(worker -> turn.forget(ConversationId.crew(crew.id(), worker.name())));
        Crew closed = crew.update(worker -> worker.state().isFinished() ? worker
                : worker.finished(WorkerState.CANCELLED, now, null, null)).markNotified();
        store.save(closed);
        recovered.add(closed);
        unfinished.forEach(worker -> meterWorker(worker.startedAt(), WorkerState.CANCELLED, now));
        finish(closed, AgentMeters.CREW_ABANDONED, now);
    }

    private void resume(List<Crew> unfinished, List<Crew> recovered) {
        var now = clock.instant();
        List<Crew> started = new ArrayList<>();
        List<Crew> notStarted = new ArrayList<>();
        for (Crew crew : unfinished) {
            boolean hadStarted = crew.workers().stream().anyMatch(worker -> worker.state() != WorkerState.QUEUED);
            List<CrewWorker> interrupted = crew.workers().stream()
                    .filter(worker -> worker.state() == WorkerState.RUNNING).toList();
            interrupted.forEach(worker -> turn.forget(ConversationId.crew(crew.id(), worker.name())));
            Crew updated = crew.update(worker -> worker.state() == WorkerState.RUNNING
                    ? worker.finished(WorkerState.INTERRUPTED, now, null, null) : worker);
            interrupted.forEach(worker -> meterWorker(worker.startedAt(), WorkerState.INTERRUPTED, now));
            updated = resolveDependencies(updated, null, now);
            if (updated.settled()) {
                Crew closed = updated.markNotified();
                store.save(closed);
                recovered.add(closed);
                finish(closed, AgentMeters.CREW_ABANDONED, now);
                continue;
            }
            store.save(updated);
            Log.debugf("Crew resumed crew=%s interrupted=%d queued=%d", updated.id(), interrupted.size(),
                    count(updated, WorkerState.QUEUED));
            (hadStarted ? started : notStarted).add(updated);
        }
        started.addAll(notStarted);
        for (Crew crew : started) {
            if (running.size() < settings.maxActive()) {
                run(crew);
            } else {
                waiting.put(crew.id(), crew);
            }
        }
    }

    /** Interrupts the workers and leaves the board as it is, so the next start resumes or cancels what was unfinished. */
    synchronized void stop() {
        stopping = true;
        alive.forEach(Job::interrupt);
        alive.forEach(Job::cancelDeadline);
        crewDeadlines.values().forEach(deadline -> deadline.cancel(false));
        crewDeadlines.clear();
        traces.values().forEach(CrewTracing.Run::interrupted);
        traces.clear();
        timers.shutdownNow();
    }

    private void dispatch() {
        while (!stopping && alive.size() < concurrency) {
            Crew crew = null;
            CrewWorker next = null;
            for (Crew candidate : running.values()) {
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
            String prompt = CrewResultFrame.workerPrompt(workerPromptPrefix(), crew, next);
            Job job = new Job(crew.id(), next.name(), prompt, crew.origin(), now, next.model(), trace);
            trace.started(next.name());
            Crew updated = crew.update(next.name(), worker -> worker.started(now));
            running.put(crew.id(), updated);
            saveQuietly(updated);
            alive.add(job);
            executor.execute(() -> work(job));
            job.deadline = timers.schedule(() -> expire(job), settings.workerTimeout().toMillis(),
                    TimeUnit.MILLISECONDS);
        }
    }

    private void work(Job job) {
        String output = null;
        Throwable failure = null;
        try {
            if (job.attach()) {
                output = runTurn(job);
            }
        } catch (RuntimeException | Error caught) {
            failure = caught;
        } finally {
            Crew finished;
            CrewWorker worker = null;
            Crew board = null;
            boolean lateReturn;
            synchronized (this) {
                lateReturn = failure != null && alreadyEnded(job);
                job.thread = null;
                clearCancellationInterrupt();
                job.cancelDeadline();
                if (failure == null) {
                    finished = settle(job, WorkerState.DONE, bounded(output, settings.maxResultChars()), null);
                } else if (job.halted
                        || FailureChain.first(failure, ModelScope.BudgetExhausted.class).isPresent()) {
                    if (job.shareExceeded) {
                        finished = settle(job, WorkerState.CANCELLED, partialResult(job.lastAssistantText), "budget");
                    } else {
                        finished = settle(job, WorkerState.CANCELLED, null, null);
                    }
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
                if (crew != null && crew.stopReason() == Crew.StopReason.BUDGET) {
                    Log.infof("Crew %s worker %s stopped: token budget reached (%d of %d)", job.crewId, job.name,
                            crew.tokens(), settings.maxTokens());
                } else if (job.shareExceeded && crew != null) {
                    Log.infof("Crew %s worker %s stopped: token share reached (%d of %d)", job.crewId, job.name,
                            worker.tokens(), workerShare(crew));
                } else {
                    String reason = worker.error() == null || worker.error().isBlank() ? "cancelled" : worker.error();
                    Log.infof("Crew %s worker %s stopped (%s)", job.crewId, job.name, reason);
                }
            }
            case INTERRUPTED -> Log.infof("Crew %s worker %s stopped (interrupted)", job.crewId, job.name);
            case DONE, QUEUED, RUNNING -> { }
        }
    }

    private String runTurn(Job job) {
        MDC.put(CREW_MDC, job.crewId);
        try (Scope ignored = job.trace.enter(job.name)) {
            return ModelScope.callAs(servedName(job.model), job,
                    () -> turn.run(ConversationId.crew(job.crewId, job.name), job.prompt, job.origin));
        } finally {
            MDC.remove(CREW_MDC);
        }
    }

    private static String servedName(SpecialistsConfig.Tier tier) {
        return switch (tier) {
            case DEFAULT -> null;
            case FALLBACK -> ServedTier.FALLBACK;
            case PRIMARY -> ServedTier.PRIMARY;
            case SECONDARY -> ServedTier.SECONDARY;
        };
    }

    /**
     * Adds the tokens one model answer reported to both the worker and the crew. Passing the crew budget stops
     * the crew; otherwise passing the worker's share halts only that worker after its current call while the rest
     * of the crew keeps running.
     */
    private void spend(Job job, int tokens) {
        Crew ended = null;
        synchronized (this) {
            Crew crew = running.get(job.crewId);
            if (crew == null) {
                return;
            }
            crew = crew.withTokens(crew.tokens() + tokens)
                    .update(job.name, worker -> worker.withTokens(worker.tokens() + tokens));
            running.put(crew.id(), crew);
            meters.crewWorkerTokens(tokens);
            long budget = settings.maxTokens();
            if (budget > 0 && crew.tokens() > budget && crew.stopReason() == null) {
                ended = stopForBudget(crew);
            } else {
                if (crew.stopReason() == null) {
                    long share = workerShare(crew);
                    long workerTokens = crew.workers().stream()
                            .filter(worker -> worker.name().equals(job.name))
                            .mapToLong(CrewWorker::tokens)
                            .findFirst()
                            .orElse(0L);
                    if (share > 0 && workerTokens > share) {
                        job.shareExceeded = true;
                        job.halted = true;
                    }
                }
                saveQuietly(crew);
            }
        }
        close(ended, false);
    }

    private Crew stopForBudget(Crew crew) {
        var now = clock.instant();
        List<CrewWorker> queued = crew.workers().stream().filter(worker -> worker.state() == WorkerState.QUEUED)
                .toList();
        Crew stopped = crew.stoppedFor(Crew.StopReason.BUDGET).update(worker -> worker.state() == WorkerState.QUEUED
                ? worker.finished(WorkerState.CANCELLED, now, null, null) : worker);
        running.put(stopped.id(), stopped);
        queued.forEach(worker -> meterWorker(worker.startedAt(), WorkerState.CANCELLED, now));
        CrewTracing.Run trace = traceOf(stopped.id());
        queued.forEach(worker -> trace.workerEnded(worker.name(), AgentMeters.WORKER_CANCELLED, false));
        alive.stream().filter(job -> job.crewId.equals(stopped.id())).forEach(job -> job.halted = true);
        if (stopped.settled()) {
            return conclude(stopped, AgentMeters.CREW_CANCELLED);
        }
        saveQuietly(stopped);
        return null;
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
        synchronized (this) {
            if (job.settled || stopping) {
                return;
            }
            finished = settle(job, WorkerState.TIMEOUT, null, null);
            job.interrupt();
        }
        close(finished, false);
    }

    private void expireCrew(String crewId) {
        Crew finished;
        synchronized (this) {
            if (stopping) {
                return;
            }
            Crew crew = running.get(crewId);
            if (crew == null || crew.settled()) {
                return;
            }
            var now = clock.instant();
            List<CrewWorker> unfinished = unfinished(crew);
            Crew closed = crew.update(worker -> {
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
        Crew updated = crew.update(job.name, worker -> worker.finished(state, now, output, error));
        meterWorker(job.startedAt, state, now);
        job.trace.workerEnded(job.name, workerOutcome(state),
                state == WorkerState.FAILED || state == WorkerState.TIMEOUT);
        updated = resolveDependencies(updated, job.trace, now);
        running.put(job.crewId, updated);
        if (updated.settled()) {
            return conclude(updated, outcomeOf(updated));
        }
        saveQuietly(updated);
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
        while (!stopping && running.size() < settings.maxActive() && next.hasNext()) {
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
        Log.debugf("Crew finished crew=%s outcome=%s stop=%s duration=%dms done=%d failed=%d timeout=%d "
                + "cancelled=%d interrupted=%d", crew.id(), outcome,
                crew.stopReason() == null ? "none" : crew.stopReason(), took.toMillis(),
                count(crew, WorkerState.DONE), count(crew, WorkerState.FAILED), count(crew, WorkerState.TIMEOUT),
                count(crew, WorkerState.CANCELLED), count(crew, WorkerState.INTERRUPTED));
        ActivityRecorder.recordSafely(activityLog, new ActivityEntry(at, ActivityKind.CREW, crew.id(), outcome,
                took.toMillis(), crew.origin() == null ? null : crew.origin().providerId(),
                ConversationId.CREW_PREFIX + crew.id()));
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
        if (crew.stopReason() != null) {
            return AgentMeters.CREW_CANCELLED;
        }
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

    private void reply(Crew crew, boolean cancelled) {
        Log.infof("Crew reply started crew=%s", crew.id());
        String answer = null;
        try {
            CompletableFuture<String> call = CompletableFuture.supplyAsync(
                    () -> synthesize(crew, cancelled), executor);
            try {
                answer = call.get(settings.replyTimeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException failure) {
                call.cancel(true);
                Log.warnf("Crew reply failed crew=%s error=timeout", crew.id());
            } catch (ExecutionException failure) {
                Log.warnf("Crew reply failed crew=%s error=%s", crew.id(),
                        failure.getCause().getClass().getSimpleName());
            } catch (InterruptedException failure) {
                call.cancel(true);
                Log.warnf("Crew reply failed crew=%s error=interrupted", crew.id());
            }
        } catch (RuntimeException failure) {
            Log.warnf("Crew reply failed crew=%s error=%s", crew.id(), failure.getClass().getSimpleName());
        } finally {
            clearCancellationInterrupt();
        }
        if (answer == null || answer.isBlank()) {
            Log.infof("Crew reply fell back to the notice crew=%s", crew.id());
            notice(crew);
            return;
        }
        String clean = redactor.apply(answer.strip());
        recordSummary(crew.id(), bounded(clean, settings.maxResultChars()));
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
            return synthesis.run(CrewResultFrame.prompt(crew, cancelled, settings.maxTokens(), workerShare(crew)));
        } finally {
            MDC.remove(CREW_MDC);
        }
    }

    private synchronized void recordSummary(String id, String summary) {
        store.find(id).ifPresent(stored -> saveQuietly(stored.withSummary(summary)));
    }

    private void notice(Crew crew) {
        long share = workerShare(crew);
        if (!crew.origin().hasChat()) {
            deliverToOriginConversation(crew, CrewCards.plainText(CrewCards.finished(crew, settings.maxTokens(), share)));
            return;
        }
        try {
            notices.accept(new MessageCardReadyEvent(crew.origin().providerId(), crew.origin().chatId(),
                    CrewCards.finished(crew, settings.maxTokens(), share)));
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
                    CrewCards.channel(crew, state, workerShare(crew)), phase, threadLine));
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
            notices.accept(new MessageCardReadyEvent(crew.origin().providerId(), crew.origin().chatId(),
                    CrewCards.finished(crew, settings.maxTokens(), workerShare(crew), summary)));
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

    private String partialResult(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String partial = bounded(text, settings.maxResultChars());
        return partial.isBlank() ? null : partial;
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
        validatePlan(title, tasks, settings, permitted, redactor);
    }

    static void validatePlan(String title, List<CrewTask> tasks, SpecialistsConfig.CrewSettings settings,
            List<SpecialistsConfig.Tier> permitted, UnaryOperator<String> redactor) {
        if (title == null || title.isBlank() || title.strip().length() > MAX_TITLE) {
            throw SpecialistProblem.invalid("The title must be 1 to " + MAX_TITLE + " characters.");
        }
        if (tasks == null || tasks.isEmpty() || tasks.size() > settings.maxWorkers()) {
            throw SpecialistProblem.invalid("A crew takes 1 to " + settings.maxWorkers() + " tasks.");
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
            SpecialistsConfig.Tier.requirePermitted(permitted, modelOf(task));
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
        validateDependencies(tasks, names, settings);
    }

    private static void validateDependencies(List<CrewTask> tasks, Set<String> names,
            SpecialistsConfig.CrewSettings settings) {
        Map<String, List<String>> graph = new HashMap<>();
        for (CrewTask task : tasks) {
            List<String> after = afterOf(task);
            for (String dep : task.after() == null ? List.<String>of() : task.after()) {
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
        int limit = Math.max(1, Math.min(settings.maxDepth(), MAX_DEPTH));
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

    static SpecialistsConfig.Tier modelOf(CrewTask task) {
        return task.model() == null || task.model().isBlank() ? SpecialistsConfig.Tier.DEFAULT
                : SpecialistsConfig.Tier.parse(task.model());
    }

    static CrewGrant grantOf(CrewTask task) {
        List<String> tools = task.tools() == null ? List.of()
                : task.tools().stream().map(name -> name == null ? "" : name.strip()).distinct().toList();
        Set<MemorySlice> memory = task.memory() == null ? Set.of()
                : task.memory().stream().map(MemorySlice::parse).flatMap(Optional::stream)
                        .collect(Collectors.toUnmodifiableSet());
        return new CrewGrant(CrewAccess.parse(task.access()), tools, memory);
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
        private boolean settled;
        private boolean halted;
        private boolean shareExceeded;
        private String lastAssistantText;
        private int toolCalls;
        private Thread thread;
        private ScheduledFuture<?> deadline;

        private Job(String crewId, String name, String prompt, CrewOrigin origin, Instant startedAt,
                SpecialistsConfig.Tier model, CrewTracing.Run trace) {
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

        @Override
        public void observedText(String text) {
            synchronized (CrewService.this) {
                if (!settled && text != null && !text.isBlank()) {
                    lastAssistantText = text;
                }
            }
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
}
