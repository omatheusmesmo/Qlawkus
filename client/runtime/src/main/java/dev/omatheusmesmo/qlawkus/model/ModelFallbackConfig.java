package dev.omatheusmesmo.qlawkus.model;

import java.time.Duration;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.model")
public interface ModelFallbackConfig {

    /**
     * Circuit breaker names, one per upstream API surface. {@code io.smallrye.faulttolerance.api.
     * TypedGuard} registers a breaker's state under its {@code name()} exactly once - a second guard
     * built with the same name fails with "Circuit breaker already exists" - so a single breaker
     * cannot be shared across the independently-built chat, streaming and embedding guards. Chat and
     * streaming chat share one breaker anyway (same completions endpoint, sync vs. streamed transport);
     * embedding gets its own, since a provider incident on one surface does not imply the other is down
     * too. {@link dev.omatheusmesmo.qlawkus.health.ModelReadinessCheck} reads both by name through
     * {@code CircuitBreakerMaintenance}, without depending on any of the guards directly.
     */
    String CIRCUIT_BREAKER_CHAT = "qlawkus-primary-chat";

    /**
     * @see #CIRCUIT_BREAKER_CHAT
     */
    String CIRCUIT_BREAKER_EMBEDDING = "qlawkus-primary-embedding";

    /**
     * The breaker of the secondary chat tier (the same-provider fallback, see {@code secondaryEnabled}),
     * kept apart from the primary's so a secondary outage never reads as a primary one.
     *
     * @see #CIRCUIT_BREAKER_CHAT
     */
    String CIRCUIT_BREAKER_SECONDARY_CHAT = "qlawkus-secondary-chat";

    /**
     * Number of retries against the primary model before falling back to Ollama.
     */
    @WithDefault("3")
    int retryMaxAttempts();

    /**
     * Upper bound for all attempts of one model call on one tier, retries and the waits between them
     * included. It must be longer than the initial retry delay. Keep it above the sum of the backoff
     * delays (210 seconds with the defaults), or the last retries never run.
     */
    @WithDefault("5m")
    Duration retryMaxDuration();

    /**
     * Delay before the first retry.
     */
    @WithDefault("30s")
    Duration retryInitialDelay();

    /**
     * Delay cap the exponential backoff between retries will not exceed.
     */
    @WithDefault("120s")
    Duration retryMaxDelay();

    /**
     * How long the circuit breaker stays OPEN before allowing a HALF_OPEN probe against the primary.
     */
    @WithDefault("300s")
    Duration circuitBreakerResetTimeout();

    /**
     * Whether the fallback to Ollama is enabled.
     */
    @WithDefault("true")
    boolean fallbackEnabled();

    /**
     * Whether a same-provider secondary chat model sits between the primary and the Ollama fallback.
     * Set at startup by the provider kind (the NVIDIA kind enables it on the primary's
     * endpoint); a kind with no secondary model leaves it off, and the chain is primary then Ollama.
     */
    @WithDefault("false")
    boolean secondaryEnabled();

    /**
     * Model tiers a chat request may name. {@code primary}, {@code secondary} and {@code fallback} pin that
     * model for the turn. A name that is not in this list is refused. The default chain is used when the
     * request names none.
     */
    @WithDefault("primary,secondary,fallback")
    List<String> chatTiers();

    /**
     * When readiness treats a permanent answer from the primary provider as unable to serve.
     */
    PermanentFailure permanentFailure();

    /**
     * A permanent answer (a retired model, a revoked key, a wrong model name) is never retried, and a
     * rejected key never opens a circuit breaker nor reaches the fallback, so without this a provider
     * that fails every turn would leave readiness UP. Only the {@code interactive} workload decides the status;
     * other workloads are reported as data.
     */
    interface PermanentFailure {

        /**
         * Consecutive permanent failures on one surface (chat or embedding) of the interactive
         * workload after which readiness reports the error. On chat it also turns DOWN,
         * unless another tier is answering; on embedding it stays UP, since the agent still answers
         * without recalled facts. One success on that surface resets the count.
         */
        @WithDefault("3")
        int threshold();

        /**
         * How long a DOWN verdict holds after the last permanent failure. Past it, readiness reports
         * UP again so traffic can reach the instance and probe the provider, the way an open breaker
         * half-opens; the next permanent failure takes it straight back DOWN, a success clears it.
         * Without it, an instance taken out of rotation could never see the success that clears it.
         */
        @WithDefault("300s")
        Duration window();

        /**
         * HTTP statuses that count as a permanent provider failure. A plain 400 is left out on
         * purpose: it describes one request (an oversized context, a malformed tool schema), not a
         * provider that fails every turn.
         */
        @WithDefault("401,403,404,410")
        Set<Integer> statuses();
    }

    /**
     * The context window of each chat tier, in tokens. A call is fitted to it before it is sent: the longest
     * tool results are cut first, and a call that still does not fit is refused with the numbers rather than
     * sent. A tier with no window is sent as it is.
     */
    ContextWindow contextWindow();

    /**
     * Context windows per tier.
     */
    interface ContextWindow {

        /**
         * Context window of the primary model. Unset, the primary is not measured.
         */
        OptionalInt primary();

        /**
         * Context window of the secondary model. Unset, the secondary is not measured.
         */
        OptionalInt secondary();

        /**
         * Context window of the Ollama fallback. Unset, it is read from
         * {@code quarkus.langchain4j.ollama."fallback".chat-model.model-options.num-ctx}, the size Ollama is
         * asked to load the model with; with neither set the fallback is not measured. Ollama does not refuse
         * a prompt longer than its window: it drops the start of it, the instructions and the tools first.
         */
        OptionalInt fallback();
    }

    /**
     * Fallback configuration.
     */
    Fallback fallback();

    /**
     * Fallback settings.
     */
    interface Fallback {

        /**
         * Ollama fallback configuration.
         */
        Ollama ollama();

        /**
         * Ollama fallback settings.
         */
        interface Ollama {

            /**
             * Base URL of the Ollama fallback server.
             */
            @WithDefault("http://localhost:11434")
            String baseUrl();

            /**
             * Chat model name for Ollama fallback.
             */
            @WithDefault("qwen3.5:4b")
            String chatModel();

            /**
             * Embedding model name for Ollama fallback.
             */
            @WithDefault("mxbai-embed-large")
            String embeddingModel();

            /**
             * Timeout for Ollama fallback requests.
             */
            @WithDefault("120s")
            Duration timeout();
        }
    }
}
