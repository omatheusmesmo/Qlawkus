package dev.omatheusmesmo.qlawkus.model;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.ollama.OllamaChatRequestParameters;
import dev.langchain4j.model.output.TokenUsage;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.quarkus.logging.Log;
import io.quarkiverse.langchain4j.ModelName;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.ConfigProvider;

import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Wraps the primary model with retries, a circuit breaker and a switch through the fallback tiers, all
 * from {@link PrimaryChatGuard}. The tiers, in order: the primary, then the same-provider secondary
 * (enabled by the provider kind, see {@link ModelFallbackConfig#secondaryEnabled()}), then the local
 * Ollama fallback. The secondary runs behind its own {@link SecondaryChatGuard}, so an open secondary
 * breaker goes straight to Ollama.
 *
 * <p>Both delegates are called through {@code chat()} rather than {@code doChat()}. That distinction
 * decides whether the platform can see the agent at all: {@code chat()} is the entry point whose
 * default implementation wraps the call in the model's {@code listeners()}, and {@code doChat()} is
 * the raw call underneath it. Reaching for {@code doChat()} skips every {@link
 * dev.langchain4j.model.chat.listener.ChatModelListener} quarkus-langchain4j attaches - the token
 * and duration meters, the estimated cost, the tracing spans - and does so silently, since the call
 * itself works perfectly.
 */
@Alternative
@Priority(1)
@ApplicationScoped
public class FallbackChatModel implements ChatModel {

    static final String OLLAMA_NUM_CTX = "quarkus.langchain4j.ollama.\"fallback\".chat-model.model-options.num-ctx";

    private final ChatModel delegate;
    private final ChatModel secondary;
    private final ChatModel fallback;
    private final PrimaryChatGuard guard;
    private final SecondaryChatGuard secondaryGuard;
    private final ModelFallbackConfig config;
    private final OptionalInt primaryWindow;
    private final OptionalInt secondaryWindow;
    private final OptionalInt fallbackWindow;

    @Inject
    public FallbackChatModel(
            @ModelName("primary") ChatModel delegate,
            @ModelName("secondary") ChatModel secondary,
            @ModelName("fallback") ChatModel fallback,
            PrimaryChatGuard guard,
            SecondaryChatGuard secondaryGuard,
            ModelFallbackConfig config) {
        this.delegate = delegate;
        this.secondary = secondary;
        this.fallback = fallback;
        this.guard = guard;
        this.secondaryGuard = secondaryGuard;
        this.config = config;
        ModelFallbackConfig.ContextWindow windows = config.contextWindow();
        this.primaryWindow = windows == null ? OptionalInt.empty() : windows.primary();
        this.secondaryWindow = windows == null ? OptionalInt.empty() : windows.secondary();
        this.fallbackWindow = windows != null && windows.fallback().isPresent() ? windows.fallback() : ollamaNumCtx();
        Log.info("FallbackChatModel initialized with @ModelName(\"primary\") delegate");
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        ChatResponse response = answer(request);
        recordUsage(response);
        return response;
    }

    /** A streamed turn is left alone: its last event already carries the sum of its calls. */
    private static void recordUsage(ChatResponse response) {
        AgentTurn turn = AgentTurn.current();
        TokenUsage usage = response == null ? null : response.tokenUsage();
        if (turn != null && !turn.streamed() && usage != null) {
            turn.addUsage(usage.inputTokenCount(), CachedInputTokens.of(usage), usage.outputTokenCount());
        }
    }

    private ChatResponse answer(ChatRequest request) {
        ModelScope.admit();
        Optional<String> pinned = ModelScope.pinnedTier();
        if (pinned.isPresent()) {
            return pinnedCall(request, pinned.get());
        }
        if (!config.fallbackEnabled()) {
            return guard.callPrimaryOnly(() -> callPrimary(request));
        }
        String next = config.secondaryEnabled() ? AgentMeters.TIER_SECONDARY : AgentMeters.TIER_FALLBACK;
        return guard.call(() -> callPrimary(request), next, () -> afterPrimary(request));
    }

    /**
     * A turn pinned to one tier gets that tier and no other: a failure is the turn's failure, not a switch to
     * the next tier, because the owner chose the model.
     */
    private ChatResponse pinnedCall(ChatRequest request, String tier) {
        return switch (tier) {
            case ServedTier.PRIMARY -> guard.callPrimaryOnly(() -> callPrimary(request));
            case ServedTier.SECONDARY -> {
                if (!config.secondaryEnabled()) {
                    throw new IllegalStateException("The secondary model tier is not configured.");
                }
                yield secondaryGuard.call(
                        () -> callSecondary(request),
                        () -> {
                            throw new IllegalStateException("The pinned secondary model tier failed.");
                        });
            }
            case ServedTier.FALLBACK -> ollama(request);
            default -> throw new IllegalArgumentException("Unknown model tier: " + tier);
        };
    }

    private ChatResponse afterPrimary(ChatRequest request) {
        if (!config.secondaryEnabled()) {
            return ollama(request);
        }
        return secondaryGuard.call(
                () -> callSecondary(request),
                () -> ollama(request));
    }

    private ChatResponse callPrimary(ChatRequest request) {
        ModelScope.admit();
        return ServedTier.answered(ServedTier.PRIMARY,
                guard.withDeadline(() -> delegate.chat(fitted(request, ServedTier.PRIMARY, primaryWindow))));
    }

    private ChatResponse callSecondary(ChatRequest request) {
        ModelScope.admit();
        return ServedTier.answered(ServedTier.SECONDARY, secondaryGuard.withDeadline(() -> secondary.chat(
                fitted(FallbackRequests.forFallback(request), ServedTier.SECONDARY, secondaryWindow))));
    }

    private ChatResponse ollama(ChatRequest request) {
        ModelScope.admit();
        return ServedTier.answered(ServedTier.FALLBACK,
                fallback.chat(fitted(sanitizeForOllama(request), ServedTier.FALLBACK, fallbackWindow)));
    }

    /**
     * The request fitted to the tier's window, when the tier has one. A cut is logged with the numbers only,
     * never the text, since the text is the owner's conversation and what tools read.
     */
    static ChatRequest fitted(ChatRequest request, String tier, OptionalInt window) {
        if (window.isEmpty()) {
            return request;
        }
        ChatRequest fitted = ContextBudget.fit(request, tier, window.getAsInt());
        if (fitted != request) {
            Log.warnf("Cut tool results to fit the %s model's context window: about %d tokens down to %d of %d",
                    tier, ContextBudget.estimate(request), ContextBudget.estimate(fitted), window.getAsInt());
        }
        return fitted;
    }

    static OptionalInt ollamaNumCtx() {
        return ConfigProvider.getConfig()
                .getOptionalValue(OLLAMA_NUM_CTX, Integer.class)
                .map(OptionalInt::of)
                .orElse(OptionalInt.empty());
    }

    @Override
    public ChatRequestParameters defaultRequestParameters() {
        return delegate.defaultRequestParameters();
    }

    @Override
    public Set<Capability> supportedCapabilities() {
        return delegate.supportedCapabilities();
    }

    /**
     * Omits modelName on purpose: the request carries the primary provider's model id, which the Ollama
     * fallback does not have, so the langchain4j-ollama model applies its configured chat-model.model-name.
     */
    static ChatRequest sanitizeForOllama(ChatRequest request) {
        OllamaChatRequestParameters ollamaParams = OllamaChatRequestParameters.builder()
                .temperature(request.temperature())
                .topP(request.topP())
                .topK(request.topK())
                .maxOutputTokens(request.maxOutputTokens())
                .stopSequences(request.stopSequences())
                .toolSpecifications(request.toolSpecifications())
                .toolChoice(request.toolChoice())
                .responseFormat(request.responseFormat())
                .build();
        return ChatRequest.builder()
                .messages(request.messages())
                .parameters(ollamaParams)
                .build();
    }
}
