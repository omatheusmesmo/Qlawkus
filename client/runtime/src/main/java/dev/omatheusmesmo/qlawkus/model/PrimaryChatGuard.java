package dev.omatheusmesmo.qlawkus.model;

import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.faulttolerance.exceptions.BulkheadException;
import org.eclipse.microprofile.faulttolerance.exceptions.CircuitBreakerOpenException;

import dev.langchain4j.exception.NonRetriableException;
import dev.langchain4j.exception.UnsupportedFeatureException;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.metrics.CircuitStates;
import dev.omatheusmesmo.qlawkus.usage.SpendLimitReachedException;
import io.quarkus.logging.Log;
import io.quarkus.runtime.Startup;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import io.smallrye.faulttolerance.api.TypedGuard;

/**
 * The retry + circuit breaker + fallback pipeline shared by {@link FallbackChatModel} and {@link
 * FallbackStreamingChatModel}, both of which talk to the same primary completions endpoint over
 * different transports. A {@code TypedGuard} registers its circuit breaker under {@code name()}
 * exactly once - a second guard built with the same name throws "Circuit breaker already exists" -
 * so the two callers cannot each build their own guard and still share breaker state; they share
 * this single {@code @ApplicationScoped} instance instead.
 *
 * <p>
 * The fallback destination differs per caller (a plain blocking call for {@link
 * FallbackChatModel}, a bridged streaming call for {@link FallbackStreamingChatModel}) and per call
 * (the in-flight request and handler), so it cannot be baked into the guard at construction time.
 * {@link #call} carries it through a {@link ThreadLocal}, safe because {@code TypedGuard} invokes
 * every attempt - including the fallback handler - on the calling thread; nothing here is offloaded
 * to another executor.
 *
 * <p>
 * This is also why {@link dev.omatheusmesmo.qlawkus.agent.AgentService} carries no fault-tolerance
 * annotations of its own: protecting one model call here, rather than the whole tool-calling turn at
 * the AI service level, is what keeps a retry from replaying a tool call that already succeeded (see
 * the javadoc on {@code AgentService}).
 */
@ApplicationScoped
@Startup
public class PrimaryChatGuard {

    static final List<Class<? extends Throwable>> NON_RETRYABLE = List.of(NonRetriableException.class,
            UnsupportedFeatureException.class, ModelScope.BudgetExhausted.class, AbandonedCallException.class);

    // Local contention says nothing about the provider. Only the fallback policy depends on the workload.
    private static final List<Class<? extends Throwable>> BREAKER_IGNORES = concat(NON_RETRYABLE, BulkheadException.class);

    /**
     * {@code abortOn} also covers an already-open circuit: retrying into a breaker that just rejected
     * the call wastes the backoff budget on certain rejections, so this aborts straight to fallback.
     */
    static final List<Class<? extends Throwable>> RETRY_ABORTS_ON = concat(
            concat(concat(BREAKER_IGNORES, CircuitBreakerOpenException.class), ModelTimeoutException.class),
            MissingModelException.class);

    static List<Class<? extends Throwable>> concat(
            List<Class<? extends Throwable>> base, Class<? extends Throwable> extra) {
        List<Class<? extends Throwable>> combined = new ArrayList<>(base);
        combined.add(extra);
        return List.copyOf(combined);
    }

    private final Map<String, TypedGuard<ChatResponse>> guards = new LinkedHashMap<>();
    private final WorkloadGuards workloads;
    private final AgentMeters meters;
    private final PermanentFailures failures;
    private final ThreadLocal<Tier> currentFallback = new ThreadLocal<>();
    private final ClientDeadline deadline = ClientDeadline.forModel("primary");

    /** The next tier for the call in flight: its meter tag and the attempt that serves it. */
    record Tier(String name, Supplier<ChatResponse> serve) {
    }

    @Inject
    public PrimaryChatGuard(ModelFallbackConfig config, AgentMeters meters, WorkloadGuards workloads,
            PermanentFailures failures) {
        this.meters = meters;
        this.workloads = workloads;
        this.failures = failures;
        for (String workload : workloads.names()) {
            guards.put(workload, buildGuard(config, workload));
        }
    }

    /**
     * Builds one guard per workload. Each guard object carries its own breaker and bulkhead instance,
     * which is what makes the isolation real: a batch job that trips its breaker cannot open the one
     * the owner's next message goes through. Guards are built once per workload at startup and never
     * on a call path, both because construction is not cheap and because breaker names must stay
     * unique - the library will not object if they collide.
     */
    private TypedGuard<ChatResponse> buildGuard(ModelFallbackConfig config, String workload) {
        Duration budget = RetryBudget.of(config);
        TypedGuard.Builder<ChatResponse> builder = TypedGuard.create(ChatResponse.class)
                .withRetry()
                .maxRetries(config.retryMaxAttempts())
                .maxDuration(budget.toMillis(), ChronoUnit.MILLIS)
                .abortOn(RETRY_ABORTS_ON)
                .delay(config.retryInitialDelay().toMillis(), ChronoUnit.MILLIS)
                .withCustomBackoff()
                .strategy(() -> new RateLimitAwareBackoff(config.retryInitialDelay(), config.retryMaxDelay(), budget))
                .done()
                .done()
                .withCircuitBreaker()
                .name(workloads.breakerName(WorkloadGuards.CHAT, workload))
                .requestVolumeThreshold(config.retryMaxAttempts() + 1)
                .failureRatio(1.0)
                .delay(config.circuitBreakerResetTimeout().toMillis(), ChronoUnit.MILLIS)
                .skipOn(BREAKER_IGNORES)
                .done()
                .withFallback()
                .skipOn(rejectionAborts(workload))
                .handler(cause -> onFallback(cause, workload))
                .done();
        workloads.applyBulkhead(builder, workload);
        return builder.build();
    }

    /**
     * What the fallback refuses to mask for this workload. A workload that does not fall back on
     * rejection adds {@code BulkheadException} here, so a throttled background call abandons the run
     * instead of spending the secondary provider on work nobody is waiting for. A synchronous
     * bulkhead rejects rather than queues, so without this every throttled job would quietly
     * re-target the fallback.
     */
    private List<Class<? extends Throwable>> rejectionAborts(String workload) {
        if (workloads.policy(workload).fallbackOnReject()) {
            return NON_RETRYABLE;
        }
        return BREAKER_IGNORES;
    }

    /**
     * Registers the breaker state as a gauge, read on scrape through {@code CircuitBreakerMaintenance},
     * a read-only lookup, so polling can never promote a state as a side effect. The gauge is bound to
     * this bean because Micrometer holds only a weak reference to the gauged object, and this
     * {@code @ApplicationScoped} instance outlives the registry.
     */
    @PostConstruct
    void publishCircuitState() {
        for (String workload : guards.keySet()) {
            String breaker = workloads.breakerName(WorkloadGuards.CHAT, workload);
            meters.circuitState(AgentMeters.SURFACE_CHAT, workload, this,
                    guard -> CircuitStates.code(CircuitBreakerMaintenance.get().currentState(breaker)));
        }
    }

    /**
     * The fallback handler, and therefore the exact moment the primary provider is abandoned for this
     * call. Counting here rather than inspecting the breaker means a switch is recorded even when the
     * circuit never opens, which is the common case for a single transient failure.
     *
     * <p>
     * When the primary does not serve the model and no later tier answers either, the primary's own
     * refusal is what the caller sees: it names the setting to fix, while the last tier usually fails only
     * because it was never set up.
     */
    private ChatResponse onFallback(Throwable cause, String workload) {
        Tier tier = currentFallback.get();
        if (tier == null) {
            if (cause instanceof RuntimeException runtime) {
                throw runtime;
            }
            throw new RuntimeException(cause);
        }
        meters.fallback(AgentMeters.SURFACE_CHAT, tier.name());
        RuntimeException refusal = cause instanceof MissingModelException missing ? missing.refusal() : null;
        Log.warnf("Primary chat model failed: %s Answering with the %s tier.",
                ModelProblems.explain(refusal == null ? cause : refusal), tier.name());
        try {
            ChatResponse answer = tier.serve().get();
            failures.nextTier(WorkloadGuards.CHAT, workload, answer != null);
            return answer;
        } catch (ModelScope.BudgetExhausted | SpendLimitReachedException refused) {
            throw refused;
        } catch (RuntimeException tierFailure) {
            failures.nextTier(WorkloadGuards.CHAT, workload, false);
            if (refusal == null) {
                throw tierFailure;
            }
            refusal.addSuppressed(tierFailure);
            throw refusal;
        }
    }

    /** Runs the blocking primary call under the deadline described on {@link ClientDeadline}. */
    public ChatResponse withDeadline(Supplier<ChatResponse> call) {
        return deadline.run(call);
    }

    /**
     * Runs {@code primary} through the active workload guard (bulkhead, retries, circuit breaker)
     * without switching to a fallback tier on failure.
     */
    public ChatResponse callWithoutFallback(Supplier<ChatResponse> primary) {
        String workload = resolve(WorkloadContext.current());
        currentFallback.remove();
        return guards.get(workload).get(() -> failures.observe(WorkloadGuards.CHAT, workload,
                () -> ModelTimeoutException.guarding(() -> ProviderUnavailableException.guarding(primary))));
    }

    /**
     * Runs {@code primary}, retrying and eventually falling back to {@code fallback} per the policy
     * above. Exceptions in {@link #NON_RETRYABLE} skip both retry and fallback and propagate as-is -
     * a rejected key or request should surface, not be masked by a silent switch to the next tier. A model
     * the provider does not serve is not retried but does go to the next tier (see {@link MissingModelException}).
     */
    public ChatResponse call(Supplier<ChatResponse> primary, Supplier<ChatResponse> fallback) {
        return call(primary, AgentMeters.TIER_FALLBACK, fallback);
    }

    /**
     * As {@link #call(Supplier, Supplier)}, naming the tier {@code fallback} serves so the switch is
     * metered as that tier.
     */
    public ChatResponse call(Supplier<ChatResponse> primary, String tier, Supplier<ChatResponse> fallback) {
        String workload = resolve(WorkloadContext.current());
        currentFallback.set(new Tier(tier, fallback));
        try {
            return guards.get(workload).get(() -> failures.observe(WorkloadGuards.CHAT, workload,
                    () -> MissingModelException.guarding(() -> ModelTimeoutException.guarding(
                            () -> ProviderUnavailableException.guarding(primary)))));
        } finally {
            currentFallback.remove();
        }
    }

    /**
     * Runs {@code primary} once with no retry, breaker or fallback, which is what the callers do when
     * the fallback is disabled. It still goes through here so its outcome reaches readiness: a
     * permanent failure is no less permanent for having nowhere to fall back to.
     */
    public ChatResponse callPrimaryOnly(Supplier<ChatResponse> primary) {
        try {
            return failures.observe(WorkloadGuards.CHAT, resolve(WorkloadContext.current()), primary);
        } catch (ModelScope.BudgetExhausted | SpendLimitReachedException refused) {
            throw refused;
        } catch (RuntimeException failure) {
            Log.warnf("Primary chat model failed: %s No fallback is configured. %s",
                    ModelProblems.explain(failure), ModelProblems.NO_FALLBACK_ACTION);
            throw failure;
        }
    }

    /**
     * An unknown workload resolves to the interactive guard rather than failing. A name that reaches
     * here without a guard is a configuration mistake, and refusing the call would turn a typo into
     * an outage on the path a person is waiting on. Outcomes are recorded under the resolved name, so
     * they land on the workload whose guard actually ran.
     */
    private String resolve(String workload) {
        if (!guards.containsKey(workload)) {
            Log.warnf("Unknown model workload '%s', using %s", workload, WorkloadContext.INTERACTIVE);
            return WorkloadContext.INTERACTIVE;
        }
        return workload;
    }
}
