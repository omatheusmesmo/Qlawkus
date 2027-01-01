package dev.omatheusmesmo.qlawkus.metrics;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.ToDoubleFunction;
import java.util.function.ToLongFunction;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.metrics.CompactionSteps.Saving;
import dev.omatheusmesmo.qlawkus.task.TaskAuditEvent;
import dev.omatheusmesmo.qlawkus.task.TaskAuditEvent.Stage;
import io.micrometer.core.instrument.DistributionSummary;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.FunctionTimer;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import io.quarkiverse.langchain4j.compaction.CompactionReport;
import io.quarkus.logging.Log;

/**
 * The one place every Qlawkus metric name is written down, and the only thing in the agent that
 * touches a {@link MeterRegistry} directly.
 *
 * <p>
 * A metric name is a public contract: it becomes a time series, then a dashboard panel, then an
 * alert. Renaming one later breaks history silently, so the names live here as constants rather than
 * as string literals spread across call sites, the same single-source discipline that governs
 * {@code MemorySource} and {@code CompositionPaths}.
 *
 * <p>
 * Telemetry is composable, so the registry may legitimately be absent: {@code micrometer-core} is
 * an always-present API, while the registry and exporter ship in the optional
 * {@code qlawkus-observability} extension. When no registry bean is resolvable every method here is
 * a no-op, which is what lets a locked-down distribution omit telemetry at module level instead of
 * by flag.
 */
@ApplicationScoped
public class AgentMeters {

    public static final String RETRIEVAL_QUERIES = "qlawkus.retrieval.queries";
    public static final String RETRIEVAL_FACTS = "qlawkus.retrieval.facts";
    public static final String RETRIEVAL_SCORE = "qlawkus.retrieval.score";
    public static final String RETRIEVAL_DURATION = "qlawkus.retrieval.duration";

    public static final String EMBEDDING_FACTS = "qlawkus.embedding.facts";
    public static final String EMBEDDING_SEGMENTS = "qlawkus.embedding.segments";
    public static final String EMBEDDING_OVERSIZED = "qlawkus.embedding.oversized";

    public static final String JOB_DURATION = "qlawkus.job.duration";
    public static final String JOB_ITEMS = "qlawkus.job.items";
    public static final String HEARTBEAT_RUNS = "qlawkus.heartbeat.runs";

    public static final String AUTONOMY_PAUSED = "qlawkus.autonomy.paused";
    public static final String AUTONOMY_SKIPPED = "qlawkus.autonomy.skipped";

    /** Messages the agent sends by itself that had to wait, by origin and by what became of them. */
    public static final String MESSAGES_HELD = "qlawkus.messaging.held";

    /** The part of a spending limit that is spent, by period. */
    public static final String SPEND_USED = "qlawkus.spend.used";

    /** Model calls that were not made because of a spending limit, by what they were for. */
    public static final String SPEND_REFUSED = "qlawkus.spend.refused";

    public static final String MODEL_FALLBACK = "qlawkus.model.fallback";

    public static final String SKILL_EXTRACTOR = "qlawkus.skills.extractor";

    public static final String TOOL_UNKNOWN = "qlawkus.agent.tool.unknown";
    public static final String TURN_CEILING = "qlawkus.agent.turn.ceiling";

    public static final String SHELL_JOB_STARTED = "qlawkus.shell.job.started";
    public static final String SHELL_JOB_FINISHED = "qlawkus.shell.job.finished";
    public static final String SHELL_JOB_DURATION = "qlawkus.shell.job.duration";

    /** The {@code tier} tag of {@link #MODEL_FALLBACK} when the same-provider secondary takes over. */
    public static final String TIER_SECONDARY = "secondary";

    /** The {@code tier} tag of {@link #MODEL_FALLBACK} when the Ollama fallback takes over. */
    public static final String TIER_FALLBACK = "fallback";
    public static final String MODEL_CIRCUIT_STATE = "qlawkus.model.circuit.state";

    /** Model surfaces. Separate breakers, because chat and embeddings can fail independently. */
    public static final String SURFACE_CHAT = "chat";
    /** Default workload tag, so the pre-workload gauge keeps a stable label set. */
    public static final String WORKLOAD_INTERACTIVE = "interactive";

    public static final String SURFACE_EMBEDDING = "embedding";

    public static final String TOOL_INVOCATIONS = "qlawkus.tool.invocations";
    public static final String TOOL_DURATION = "qlawkus.tool.duration";
    public static final String TOOL_QUARANTINED = "qlawkus.tool.quarantined";

    public static final String STORE_OPERATIONS = "qlawkus.store.operations";
    public static final String STORE_DURATION = "qlawkus.store.duration";

    public static final String TURN_GATE = "qlawkus.turn.gate";
    public static final String TURN_GATE_DURATION = "qlawkus.turn.gate.duration";

    /** The {@code outcome} tag of {@link #TURN_GATE} when the gate lets the generation run. */
    public static final String GATE_PASS = "pass";

    /** The {@code outcome} tag of {@link #TURN_GATE} when the gate skips the generation. */
    public static final String GATE_SKIP = "skip";

    /** The {@code outcome} tag of {@link #TURN_GATE} when the gate threw and the turn ran anyway. */
    public static final String GATE_ERROR = "error";

    public static final String APPROVAL_REQUESTS = "qlawkus.approval.requests";
    public static final String APPROVAL_DECISIONS = "qlawkus.approval.decisions";
    public static final String APPROVAL_EXECUTIONS = "qlawkus.approval.executions";
    public static final String APPROVAL_NEEDS_REVIEW = "qlawkus.approval.needs.review";
    public static final String APPROVAL_UNATTENDED = "qlawkus.approval.unattended";

    /** The {@code outcome} tag of {@link #APPROVAL_REQUESTS} when a gated call became a pending request. */
    public static final String APPROVAL_CREATED = "created";

    /** The {@code outcome} tag of {@link #APPROVAL_REQUESTS} when a gated call was refused before any request existed. */
    public static final String APPROVAL_REFUSED = "refused";

    /**
     * The {@code outcome} tag of {@link #APPROVAL_REQUESTS} when a conversation asked again for a call that is still pending in
     * it.
     */
    public static final String APPROVAL_REUSED = "reused";

    /** The {@code outcome} tag of {@link #APPROVAL_DECISIONS} for an owner approval. */
    public static final String DECISION_APPROVED = "approved";

    /** The {@code outcome} tag of {@link #APPROVAL_DECISIONS} for an owner denial. */
    public static final String DECISION_DENIED = "denied";

    /** The {@code outcome} tag of {@link #APPROVAL_DECISIONS} for a request that expired undecided. */
    public static final String DECISION_EXPIRED = "expired";

    /** The {@code outcome} tag of {@link #APPROVAL_DECISIONS} for a decision that was refused, such as a replay. */
    public static final String DECISION_REFUSED = "refused";

    /** The {@code outcome} tag of {@link #APPROVAL_EXECUTIONS} when the approved call completed. */
    public static final String EXECUTION_EXECUTED = "executed";

    /** The {@code outcome} tag of {@link #APPROVAL_EXECUTIONS} when the approved call failed. */
    public static final String EXECUTION_FAILED = "failed";

    /** The {@code source} tag of {@link #APPROVAL_UNATTENDED} for a call the heartbeat made. */
    public static final String UNATTENDED_SOURCE_HEARTBEAT = "heartbeat";

    /** The {@code source} tag of {@link #APPROVAL_UNATTENDED} for a call a crew worker made. */
    public static final String UNATTENDED_SOURCE_CREW = "crew";

    /** The {@code source} tag of {@link #APPROVAL_UNATTENDED} for a call a webhook trigger made. */
    public static final String UNATTENDED_SOURCE_TRIGGER = "trigger";

    /** The {@code source} tag of {@link #APPROVAL_UNATTENDED} for an unattended conversation of any other kind. */
    public static final String UNATTENDED_SOURCE_OTHER = "other";

    /** The {@code reason} tag of {@link #APPROVAL_UNATTENDED} for a delete or a send held by the unattended floor. */
    public static final String UNATTENDED_REASON_FLOOR = "floor";

    /**
     * The {@code reason} tag of {@link #APPROVAL_UNATTENDED} for a non-read held because the heartbeat is in read-only mode.
     */
    public static final String UNATTENDED_REASON_READ_ONLY = "read_only";

    /** The {@code reason} tag of {@link #APPROVAL_UNATTENDED} for a tool the build did not classify, held in read-only mode. */
    public static final String UNATTENDED_REASON_UNCLASSIFIED = "unclassified";

    public static final String EXPOSURE_ASKS = "qlawkus.guard.exposure.asks";

    public static final String CANARY_TRIPS = "qlawkus.guard.canary.trips";

    /** Values hidden from a model provider, by the detector that found them. */
    public static final String REDACTION_REPLACED = "qlawkus.redaction.replaced";

    /** Requests of the agent itself, by the client they left through. The host is no tag: the model chooses hosts. */
    public static final String EGRESS_REQUESTS = "qlawkus.egress.requests";

    public static final String CREW_RUNS = "qlawkus.crew.runs";
    public static final String CREW_DURATION = "qlawkus.crew.duration";
    public static final String CREW_WORKERS = "qlawkus.crew.workers";
    public static final String CREW_WORKER_DURATION = "qlawkus.crew.worker.duration";
    public static final String CREW_WORKER_TOKENS = "qlawkus.crew.worker.tokens";
    public static final String CREW_ACTIVE = "qlawkus.crew.active";
    public static final String CREW_QUEUED = "qlawkus.crew.queued";

    /** The {@code outcome} tag of {@link #CREW_RUNS} when every worker of the crew finished. */
    public static final String CREW_DONE = "done";

    /** The {@code outcome} tag of {@link #CREW_RUNS} when some workers finished and others did not. */
    public static final String CREW_PARTIAL = "partial";

    /** The {@code outcome} tag of {@link #CREW_RUNS} when no worker finished. */
    public static final String CREW_FAILED = "failed";

    /** The {@code outcome} tag of {@link #CREW_RUNS} when the owner or the agent cancelled the crew. */
    public static final String CREW_CANCELLED = "cancelled";

    /** The {@code outcome} tag of {@link #CREW_RUNS} when a restart found the crew unfinished and closed it. */
    public static final String CREW_ABANDONED = "abandoned";

    /** The {@code outcome} tag of {@link #CREW_WORKERS} for a worker that finished. */
    public static final String WORKER_DONE = "done";

    /** The {@code outcome} tag of {@link #CREW_WORKERS} for a worker whose turn failed. */
    public static final String WORKER_FAILED = "failed";

    /** The {@code outcome} tag of {@link #CREW_WORKERS} for a worker that ran past its deadline. */
    public static final String WORKER_TIMEOUT = "timeout";

    /** The {@code outcome} tag of {@link #CREW_WORKERS} for a worker cancelled before it finished. */
    public static final String WORKER_CANCELLED = "cancelled";

    /** The {@code outcome} tag of {@link #CREW_WORKERS} for a worker a restart found running and did not run again. */
    public static final String WORKER_INTERRUPTED = "interrupted";

    public static final String REDEPLOY_RUNS = "qlawkus.redeploy.runs";
    public static final String REDEPLOY_PHASE_DURATION = "qlawkus.redeploy.phase.duration";
    public static final String REDEPLOY_LAST_SUCCESS_AGE = "qlawkus.redeploy.last.success.age";

    public static final String TASK_RESTORED = "qlawkus.task.restored";
    public static final String TASK_FIRED = "qlawkus.task.fired";
    public static final String TASK_DELIVERY = "qlawkus.task.delivery";

    public static final String MEMORY_COMPACTION = "qlawkus.memory.compaction";
    public static final String MEMORY_COMPACTION_TOKENS_SAVED = "qlawkus.memory.compaction.tokens.saved";
    public static final String MEMORY_COMPACTION_DURATION = "qlawkus.memory.compaction.duration";
    public static final String MEMORY_COMPACTION_STEP_TOKENS_SAVED = "qlawkus.memory.compaction.step.tokens.saved";
    public static final String MEMORY_FACTS_UNINDEXED = "qlawkus.memory.facts.unindexed";

    private static final Map<Stage, String> TASK_FIRING_OUTCOMES = Map.of(
            Stage.QUEUED, "queued", Stage.KEPT, "kept", Stage.NO_REPLY, "no_reply",
            Stage.EXECUTION_FAILED, "execution_failed");
    private static final Map<Stage, String> TASK_DELIVERY_OUTCOMES = Map.of(
            Stage.DELIVERY_HELD, "held", Stage.DELIVERY_SENT, "sent", Stage.DELIVERY_PARTIAL, "partial",
            Stage.DELIVERY_FAILED, "failed", Stage.DELIVERY_NO_PROVIDER, "no_provider",
            Stage.FAILURE_NOTICE_SENT, "notice_sent", Stage.FAILURE_NOTICE_FAILED, "notice_failed");

    /** The {@code outcome} tag of {@link #TASK_RESTORED} for a stored task registered again. */
    public static final String TASK_OUTCOME_RESTORED = "restored";

    /** The {@code outcome} tag of {@link #TASK_RESTORED} for a one-time task that was due while down. */
    public static final String TASK_OUTCOME_MISSED = "missed";

    /** The {@code outcome} tag of {@link #TASK_RESTORED} for a schedule that cannot run. */
    public static final String TASK_OUTCOME_INVALID = "invalid";

    /** The {@code outcome} tag of {@link #TASK_RESTORED} for a stored task left over the task cap. */
    public static final String TASK_OUTCOME_HELD = "held";

    private static final String TAG_OUTCOME = "outcome";
    private static final String TAG_ORIGIN = "origin";
    private static final String TAG_PERIOD = "period";
    private static final String TAG_SOURCE = "source";
    private static final String TAG_REASON = "reason";
    private static final String TAG_QUESTION = "question";
    private static final String TAG_JOB = "job";
    private static final String TAG_STATE = "state";
    private static final String TAG_SURFACE = "surface";
    private static final String TAG_ACCESS = "access";
    private static final String TAG_TIER = "tier";
    private static final String TAG_WORKLOAD = "workload";
    private static final String TAG_TOOL = "tool";
    private static final String TAG_STORE = "store";
    private static final String TAG_BACKEND = "backend";
    private static final String TAG_OPERATION = "operation";
    private static final String TAG_PHASE = "phase";
    private static final String TAG_FAILED_PHASE = "failed_phase";
    private static final String TAG_PROFILE = "profile";
    private static final String TAG_STRATEGY = "strategy";
    private static final String TAG_STEP = "step";
    private static final String TAG_DETECTOR = "detector";
    private static final String TAG_ROUTE = "route";
    private static final String TAG_DECISION = "decision";
    private static final String TAG_DEGRADED = "degraded";
    private static final String TAG_FALLBACK = "fallback";

    private static final String HIT = "hit";
    private static final String MISS = "miss";
    private static final String SUCCESS = "success";
    private static final String FAILURE = "failure";
    private static final String SECONDS = "seconds";

    private final Instance<MeterRegistry> registryInstance;

    private MeterRegistry registry;

    /** Constructor used by CDI; {@link #resolveRegistry} looks the registry up once. */
    @Inject
    public AgentMeters(Instance<MeterRegistry> registryInstance) {
        this.registryInstance = registryInstance;
    }

    /**
     * Direct construction with an explicit registry, for tests and for the non-CDI constructors the
     * fact stores expose. A {@code null} registry yields inert telemetry, same as an absent one.
     */
    public AgentMeters(MeterRegistry registry) {
        this.registryInstance = null;
        this.registry = registry;
    }

    /**
     * Telemetry that records nothing, for the convenience store constructors used outside CDI. The
     * stores always hold a real instance, so no call site needs a null check.
     */
    public static AgentMeters disabled() {
        return new AgentMeters((MeterRegistry) null);
    }

    /**
     * Resolves the registry once rather than per call. Resolution is guarded because an ambiguous
     * or failed lookup must degrade to no-op telemetry, never take down the agent: nothing here is
     * worth failing a turn over.
     */
    @PostConstruct
    void resolveRegistry() {
        try {
            registry = registryInstance != null && registryInstance.isResolvable()
                    ? registryInstance.get()
                    : null;
            if (registry != null) {
                TASK_FIRING_OUTCOMES.values().forEach(outcome -> registry.counter(TASK_FIRED, TAG_OUTCOME, outcome));
                TASK_DELIVERY_OUTCOMES.values().forEach(outcome -> registry.counter(TASK_DELIVERY, TAG_OUTCOME, outcome));
            }
        } catch (RuntimeException e) {
            Log.debugf(e, "No usable MeterRegistry; agent telemetry stays disabled");
            registry = null;
        }
    }

    /** Whether a registry is present. Call sites use this to skip building tags or timing at all. */
    public boolean enabled() {
        return registry != null;
    }

    /**
     * Records one active-memory retrieval: whether anything was injected, how many facts, and the
     * score of each. The scores are what make the configured {@code min-score} judgeable, since a
     * retrieval that consistently lands just under the threshold is indistinguishable from one that
     * finds nothing until the distribution is visible.
     */
    public void retrieval(int facts, double[] scores, Duration took) {
        if (registry == null) {
            return;
        }
        registry.counter(RETRIEVAL_QUERIES, Tags.of(TAG_OUTCOME, facts > 0 ? HIT : MISS)).increment();
        summary(RETRIEVAL_FACTS, Tags.empty()).record(facts);
        for (double score : scores) {
            summary(RETRIEVAL_SCORE, Tags.empty()).record(score);
        }
        registry.timer(RETRIEVAL_DURATION, Tags.empty()).record(took);
    }

    /**
     * Runs the embedding of one fact, already split into {@code segments}, and records its outcome.
     *
     * <p>
     * The outcome is the point. Chunking cannot fail in any way worth measuring, but embedding
     * can, and a fact that never embeds is the failure that orphans a markdown file and aborts the
     * whole reconcile on the next boot. Measuring at chunk time instead would report a success
     * before anything had been sent to the model.
     *
     * <p>
     * A thrown exception is recorded as a failure and rethrown unchanged: telemetry observes the
     * embed, it never swallows what it did.
     */
    public void embedFact(int segments, Runnable embed) {
        if (registry == null) {
            embed.run();
            return;
        }
        boolean succeeded = false;
        try {
            embed.run();
            succeeded = true;
        } finally {
            registry.counter(EMBEDDING_FACTS, Tags.of(TAG_OUTCOME, succeeded ? SUCCESS : FAILURE))
                    .increment();
            if (succeeded) {
                summary(EMBEDDING_SEGMENTS, Tags.empty()).record(segments);
                if (segments > 1) {
                    registry.counter(EMBEDDING_OVERSIZED, Tags.empty()).increment();
                }
            }
        }
    }

    /**
     * Records one scheduled job run. The console already shows cron and last run; this is the time
     * series that says whether a job is getting slower or quietly processing nothing.
     */
    public void job(String job, Duration took, long items, boolean succeeded) {
        if (registry == null) {
            return;
        }
        registry.timer(JOB_DURATION, Tags.of(TAG_JOB, job, TAG_OUTCOME, succeeded ? SUCCESS : FAILURE))
                .record(took);
        summary(JOB_ITEMS, Tags.of(TAG_JOB, job)).record(items);
    }

    public void heartbeat(String outcome, Duration took, boolean succeeded) {
        if (registry != null) {
            registry.counter(HEARTBEAT_RUNS, TAG_OUTCOME, outcome).increment();
            if (!took.isZero()) {
                job("heartbeat", took, 1, succeeded);
            }
        }
    }

    /** Publishes 1 while autonomous work is paused and 0 otherwise. Micrometer holds {@code source} weakly. */
    public <T> void autonomyPaused(T source, ToDoubleFunction<T> paused) {
        if (registry != null) {
            Gauge.builder(AUTONOMY_PAUSED, source, paused).register(registry);
        }
    }

    /** Counts one step of a message that had to wait: held, released, dropped or discarded. */
    public void messageHeld(String origin, String outcome) {
        if (registry != null) {
            registry.counter(MESSAGES_HELD, TAG_ORIGIN, origin, TAG_OUTCOME, outcome).increment();
        }
    }

    /** Publishes how much of the limit of {@code period} is spent, from 0 to 1 and above. NaN without a limit. */
    public <T> void spendUsed(String period, T source, ToDoubleFunction<T> used) {
        if (registry != null) {
            Gauge.builder(SPEND_USED, source, used).tag(TAG_PERIOD, period).register(registry);
        }
    }

    public void spendRefused(String origin) {
        if (registry != null) {
            registry.counter(SPEND_REFUSED, TAG_ORIGIN, origin).increment();
        }
    }

    /** Counts one piece of work that did not start because of the pause or the spending limit. */
    public void autonomySkipped(String source) {
        if (registry != null) {
            registry.counter(AUTONOMY_SKIPPED, TAG_SOURCE, source).increment();
        }
    }

    /**
     * Times {@code work} and reports it as a run of {@code job}, where the returned value is the
     * number of items processed. Wrapping at the call site rather than intercepting keeps this honest
     * for scheduled methods, which Quarkus invokes directly on the bean.
     *
     * <p>
     * A thrown exception is recorded as a failed run and rethrown unchanged: telemetry observes
     * the job, it never swallows what the job did.
     */
    public long timeJob(String job, LongSupplier work) {
        long startedAt = System.nanoTime();
        long items = 0;
        boolean succeeded = false;
        try {
            items = work.getAsLong();
            succeeded = true;
            return items;
        } finally {
            job(job, Duration.ofNanos(System.nanoTime() - startedAt), items, succeeded);
        }
    }

    /** Times a job that reports no item count. */
    public void timeJob(String job, Runnable work) {
        timeJob(job, () -> {
            work.run();
            return 0L;
        });
    }

    /** Counts one tool name the model asked for that does not exist. */
    public void unknownTool() {
        if (registry != null) {
            registry.counter(TOOL_UNKNOWN).increment();
        }
    }

    /**
     * Counts one turn that stopped at the tool ceiling, by the most consequential access class among the tools it
     * had asked for ({@code READ} when it only looked).
     */
    public void turnCeiling(String highestAccess) {
        if (registry != null) {
            registry.counter(TURN_CEILING, Tags.of(TAG_ACCESS, highestAccess)).increment();
        }
    }

    /**
     * Counts one switch to the next model tier, per surface. {@code tier} is the tier being switched to:
     * {@link #TIER_SECONDARY} when the primary is abandoned for the same-provider model, {@link
     * #TIER_FALLBACK} when the Ollama fallback takes over.
     */
    public void fallback(String surface, String tier) {
        if (registry != null) {
            registry.counter(MODEL_FALLBACK, Tags.of(TAG_SURFACE, surface, TAG_TIER, tier)).increment();
        }
    }

    /**
     * Publishes a circuit breaker's state as a gauge, read from the supplier on every scrape. The
     * supplier is polled rather than pushed so the breaker is never mutated by being observed.
     */
    public <T> void circuitState(String surface, T source, ToDoubleFunction<T> state) {
        circuitState(surface, WORKLOAD_INTERACTIVE, source, state);
    }

    /**
     * Publishes one breaker gauge per workload. The workload tag is what makes a batch-induced open
     * breaker distinguishable from one the interactive path opened, which is the whole question the
     * isolation was built to answer.
     */
    public <T> void circuitState(String surface, String workload, T source, ToDoubleFunction<T> state) {
        if (registry != null) {
            registry.gauge(MODEL_CIRCUIT_STATE, Tags.of(TAG_SURFACE, surface, TAG_WORKLOAD, workload),
                    source, state);
        }
    }

    /**
     * Counts one decision of the turn gate, per question. Without it an operator cannot tell a gate
     * that is saving the generations it was built for from one that is quietly failing open.
     */
    public void turnGate(String question, String outcome) {
        if (registry != null) {
            registry.counter(TURN_GATE, Tags.of(TAG_QUESTION, question, TAG_OUTCOME, outcome)).increment();
        }
    }

    public void turnGateDuration(String question, Duration took) {
        if (registry != null) {
            registry.timer(TURN_GATE_DURATION, Tags.of(TAG_QUESTION, question)).record(took);
        }
    }

    /** Counts what became of one turn that could hold a skill, so a bar that lets too much or nothing through shows. */
    public void skillExtraction(String outcome) {
        if (registry != null) {
            registry.counter(SKILL_EXTRACTOR, Tags.of(TAG_OUTCOME, outcome)).increment();
        }
    }

    /** Counts one background job the shell started, so the dashboard can set it against how each one ended. */
    public void shellJobStarted() {
        if (registry != null) {
            registry.counter(SHELL_JOB_STARTED).increment();
        }
    }

    /**
     * Records the end of one background job: counted and timed by how it ended ({@code exited}, {@code killed} or
     * {@code timed_out}). The state is the only tag, so no command, label or id reaches a meter.
     */
    public void shellJobFinished(String state, Duration took) {
        if (registry == null) {
            return;
        }
        registry.counter(SHELL_JOB_FINISHED, Tags.of(TAG_STATE, state)).increment();
        registry.timer(SHELL_JOB_DURATION, Tags.of(TAG_STATE, state)).record(took);
    }

    /** Records one tool invocation, tagged per tool and by outcome because the aggregate hides which one broke. */
    public void tool(String tool, Duration took, ToolOutcome outcome) {
        if (registry == null) {
            return;
        }
        Tags tags = Tags.of(TAG_TOOL, tool, TAG_OUTCOME, outcome.tag());
        registry.counter(TOOL_INVOCATIONS, tags).increment();
        registry.timer(TOOL_DURATION, Tags.of(TAG_TOOL, tool)).record(took);
    }

    /** Counts each time a tool is taken out of the catalog for failing in a row. */
    public void toolQuarantined(String tool) {
        if (registry != null) {
            registry.counter(TOOL_QUARANTINED, Tags.of(TAG_TOOL, tool)).increment();
        }
    }

    /**
     * Records one store operation. The {@code backend} tag is what gives the
     * {@code markdown | pgvector | hybrid} switch operational meaning, since the same call costs
     * very different amounts depending on which implementation answered.
     */
    public void store(String store, String backend, String operation, Duration took, boolean succeeded) {
        if (registry == null) {
            return;
        }
        Tags tags = Tags.of(TAG_STORE, store, TAG_BACKEND, backend, TAG_OPERATION, operation);
        registry.counter(STORE_OPERATIONS, tags.and(TAG_OUTCOME, succeeded ? SUCCESS : FAILURE)).increment();
        registry.timer(STORE_DURATION, tags).record(took);
    }

    /** Counts one gated call, as a request that now waits for the owner or as a refusal before any request. */
    public void approvalRequest(String outcome) {
        if (registry != null) {
            registry.counter(APPROVAL_REQUESTS, Tags.of(TAG_OUTCOME, outcome)).increment();
        }
    }

    /** Counts one owner decision, or a refused one, so a rising refusal rate is visible on its own. */
    public void approvalDecision(String outcome) {
        if (registry != null) {
            registry.counter(APPROVAL_DECISIONS, Tags.of(TAG_OUTCOME, outcome)).increment();
        }
    }

    /** Counts one approved call that ran, by whether it completed. */
    public void approvalExecution(String outcome) {
        if (registry != null) {
            registry.counter(APPROVAL_EXECUTIONS, Tags.of(TAG_OUTCOME, outcome)).increment();
        }
    }

    /**
     * Counts one unattended call that a requirement held for the owner, by who made it and why. Recorded once per
     * call where the requirement decides, so a repeated heartbeat ask is counted again: the dedupe only reuses the
     * request, it does not undo the hold.
     */
    public void unattendedHold(String source, String reason) {
        if (registry != null) {
            registry.counter(APPROVAL_UNATTENDED, Tags.of(TAG_SOURCE, source, TAG_REASON, reason)).increment();
        }
    }

    /** Counts one call that waits for the owner because its turn read outside content, by the tool that was called. */
    public void exposureAsk(String tool) {
        if (registry != null) {
            registry.counter(EXPOSURE_ASKS, Tags.of(TAG_TOOL, tool)).increment();
        }
    }

    /** Counts a call or a reply that was stopped because it carried the planted secret. */
    public void canaryTrip(String exit) {
        if (registry != null) {
            registry.counter(CANARY_TRIPS, Tags.of(TAG_TOOL, exit)).increment();
        }
    }

    /** Counts the values one detector had replaced in one request to a model provider. */
    public void redacted(String detector, int values) {
        if (registry != null) {
            registry.counter(REDACTION_REPLACED, Tags.of(TAG_DETECTOR, detector)).increment(values);
        }
    }

    /** Counts a request that a restart found in flight and sent to the owner for review. */
    public void approvalNeedsReview() {
        if (registry != null) {
            registry.counter(APPROVAL_NEEDS_REVIEW).increment();
        }
    }

    /**
     * Counts one crew that concluded, by how it ended, and times it from its creation. The duration also
     * publishes the p50 and p95 computed in this process: a crew is a few runs a day, so the percentiles
     * need no histogram buckets to be useful.
     */
    public void crewFinished(String outcome, Duration took) {
        if (registry != null) {
            registry.counter(CREW_RUNS, TAG_OUTCOME, outcome).increment();
            Timer.builder(CREW_DURATION).tags(TAG_OUTCOME, outcome).publishPercentiles(0.5, 0.95)
                    .register(registry).record(took);
        }
    }

    /** Counts one worker that never started, so it has no duration to report: queued, then cancelled. */
    public void crewWorkerFinished(String outcome) {
        if (registry != null) {
            registry.counter(CREW_WORKERS, TAG_OUTCOME, outcome).increment();
        }
    }

    /** Counts one worker that reached a final state, and times it from when it started. */
    public void crewWorkerFinished(String outcome, Duration took) {
        if (registry != null) {
            registry.counter(CREW_WORKERS, TAG_OUTCOME, outcome).increment();
            registry.timer(CREW_WORKER_DURATION, TAG_OUTCOME, outcome).record(took);
        }
    }

    /** Counts model tokens spent by crew workers, with no per-crew or per-worker tags. */
    public void crewWorkerTokens(long tokens) {
        if (registry != null && tokens >= 0) {
            registry.counter(CREW_WORKER_TOKENS).increment(tokens);
        }
    }

    /**
     * Publishes the number of crews running now, read from the supplier on every scrape. The source is
     * the service that runs the crews: Micrometer holds it weakly, so the gauge lives as long as the service.
     */
    public <T> void crewActive(T source, ToDoubleFunction<T> active) {
        if (registry != null) {
            Gauge.builder(CREW_ACTIVE, source, active).register(registry);
        }
    }

    /** Publishes the number of crews waiting for a running one to finish, read on every scrape like {@link #crewActive}. */
    public <T> void crewQueued(T source, ToDoubleFunction<T> queued) {
        if (registry != null) {
            Gauge.builder(CREW_QUEUED, source, queued).register(registry);
        }
    }

    /**
     * Publishes the number of redeploy runs that ended one way. These are function meters over the
     * persisted redeploy history rather than in-memory counters, because the run being counted
     * restarts the process that counts it: a counter kept in memory would start again at zero on
     * the very instance the successful run produced.
     */
    public <T> void redeployRuns(String outcome, String failedPhase, T source, ToDoubleFunction<T> count) {
        if (registry != null) {
            FunctionCounter.builder(REDEPLOY_RUNS, source, count)
                    .tags(Tags.of(TAG_OUTCOME, outcome, TAG_FAILED_PHASE, failedPhase))
                    .register(registry);
        }
    }

    /**
     * Publishes the time spent in one redeploy phase, read from the persisted totals for the same
     * reason as {@link #redeployRuns}. The {@code outcome} tag is the phase's own: a build that
     * failed after ten minutes is not a slow successful build.
     */
    public <T> void redeployPhase(String phase, String outcome, T source, ToLongFunction<T> count,
            ToDoubleFunction<T> totalMillis) {
        if (registry != null) {
            FunctionTimer.builder(REDEPLOY_PHASE_DURATION, source, count, totalMillis, TimeUnit.MILLISECONDS)
                    .tags(Tags.of(TAG_PHASE, phase, TAG_OUTCOME, outcome))
                    .register(registry);
        }
    }

    /**
     * Records what one boot restore did with the stored agent tasks. Called with zero counts too, so
     * every outcome series exists from the first boot rather than appearing on its first task.
     */
    public void taskRestore(String outcome, long count) {
        if (registry != null) {
            registry.counter(TASK_RESTORED, Tags.of(TAG_OUTCOME, outcome)).increment(count);
        }
    }

    void taskTransition(@Observes TaskAuditEvent event) {
        if (registry == null)
            return;
        String firing = TASK_FIRING_OUTCOMES.get(event.stage());
        if (firing != null)
            registry.counter(TASK_FIRED, TAG_OUTCOME, firing).increment();
        String delivery = TASK_DELIVERY_OUTCOMES.get(event.stage());
        if (delivery != null)
            registry.counter(TASK_DELIVERY, TAG_OUTCOME, delivery).increment();
    }

    void onCompaction(@Observes CompactionReport report) {
        if (report == null) {
            return;
        }
        String profile = safeTag(report.profile());
        String strategy = safeTag(report.strategy());
        int saved = Math.max(0, report.tokensSaved());
        List<Saving> steps = CompactionSteps.of(report);
        Log.infof("Compacted memory %s (profile=%s, strategy=%s, tokensSaved=%d, degraded=%s, fallback=%s, steps=%s)",
                report.memoryId(), profile, strategy, saved, report.degraded(), report.fallback(),
                CompactionSteps.describe(steps));
        recordCompaction(profile, strategy, report.degraded(), report.fallback(), saved, report.duration());
        steps.forEach(step -> recordCompactionStep(profile, step.step(), step.tokensSaved()));
    }

    /** Records the tokens one step of the compaction pipeline removed, by profile and step name. */
    public void recordCompactionStep(String profile, String step, int tokensSaved) {
        if (registry == null) {
            return;
        }
        registry.counter(MEMORY_COMPACTION_STEP_TOKENS_SAVED,
                Tags.of(TAG_PROFILE, safeTag(profile), TAG_STEP, safeTag(step)))
                .increment(Math.max(0, tokensSaved));
    }

    /** Records one context compaction pass and the tokens saved for the given profile and strategy. */
    public void recordCompaction(String profile, String strategy, boolean degraded, boolean fallback, int tokensSaved) {
        recordCompaction(profile, strategy, degraded, fallback, tokensSaved, null);
    }

    /** Records one context compaction pass, tokens saved, and duration for the given profile and strategy. */
    public void recordCompaction(
            String profile, String strategy, boolean degraded, boolean fallback, int tokensSaved, Duration took) {
        if (registry == null) {
            return;
        }
        String profileTag = safeTag(profile);
        String strategyTag = safeTag(strategy);
        registry.counter(MEMORY_COMPACTION,
                Tags.of(
                        TAG_PROFILE, profileTag,
                        TAG_STRATEGY, strategyTag,
                        TAG_DEGRADED, Boolean.toString(degraded),
                        TAG_FALLBACK, Boolean.toString(fallback)))
                .increment();
        registry.counter(MEMORY_COMPACTION_TOKENS_SAVED, Tags.of(TAG_PROFILE, profileTag))
                .increment(Math.max(0, tokensSaved));
        if (took != null && !took.isNegative()) {
            registry.timer(MEMORY_COMPACTION_DURATION, Tags.of(TAG_PROFILE, profileTag)).record(took);
        }
    }

    /** Counts one request of the agent, by the client it was for and whether it left. */
    public void egressRequest(String route, boolean allowed) {
        if (registry != null) {
            registry.counter(EGRESS_REQUESTS, Tags.of(TAG_ROUTE, route, TAG_DECISION, allowed ? "allowed" : "refused"))
                    .increment();
        }
    }

    private static String safeTag(String value) {
        return value == null || value.isBlank() ? "unknown" : value;
    }

    /** Publishes the number of stored facts that currently have no vector, read on every scrape. */
    public <T> void memoryFactsUnindexed(T source, ToDoubleFunction<T> unindexed) {
        if (registry != null) {
            Gauge.builder(MEMORY_FACTS_UNINDEXED, source, unindexed).register(registry);
        }
    }

    /** Publishes the seconds since the last successful redeploy, {@code NaN} before the first one. */
    public <T> void redeployLastSuccessAge(T source, ToDoubleFunction<T> seconds) {
        if (registry != null) {
            Gauge.builder(REDEPLOY_LAST_SUCCESS_AGE, source, seconds)
                    .baseUnit(SECONDS)
                    .register(registry);
        }
    }

    private DistributionSummary summary(String name, Tags tags) {
        return DistributionSummary.builder(name).tags(tags).register(registry);
    }
}
