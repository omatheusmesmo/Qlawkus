package dev.omatheusmesmo.qlawkus.model;

import java.util.Optional;
import java.util.Set;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.inject.Inject;

import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.ollama.OllamaChatRequestParameters;
import dev.langchain4j.model.output.TokenUsage;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.quarkus.logging.Log;

/**
 * Wraps the primary model with retries, a circuit breaker and a switch through the fallback tiers, all
 * from {@link PrimaryChatGuard}. The tiers, in order: the primary, then the same-provider secondary
 * (enabled by the provider kind, see {@link ModelFallbackConfig#secondaryEnabled()}), then the local
 * Ollama fallback. The secondary runs behind its own {@link SecondaryChatGuard}, so an open secondary
 * breaker goes straight to Ollama.
 *
 * <p>
 * Both delegates are called through {@code chat()} rather than {@code doChat()}. That distinction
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

    private final ChatModel delegate;
    private final ChatModel secondary;
    private final ChatModel fallback;
    private final PrimaryChatGuard guard;
    private final SecondaryChatGuard secondaryGuard;
    private final ModelFallbackConfig config;
    private final TierWindows windows;
    private final TokenUsageNormalizer normalizer;

    public FallbackChatModel(
            @ModelTier("primary") ChatModel delegate,
            @ModelTier("secondary") ChatModel secondary,
            @ModelTier("fallback") ChatModel fallback,
            PrimaryChatGuard guard,
            SecondaryChatGuard secondaryGuard,
            ModelFallbackConfig config) {
        this(delegate, secondary, fallback, guard, secondaryGuard, config, TokenUsageNormalizer.defaults());
    }

    @Inject
    public FallbackChatModel(
            @ModelTier("primary") ChatModel delegate,
            @ModelTier("secondary") ChatModel secondary,
            @ModelTier("fallback") ChatModel fallback,
            PrimaryChatGuard guard,
            SecondaryChatGuard secondaryGuard,
            ModelFallbackConfig config,
            TokenUsageNormalizer normalizer) {
        this.delegate = delegate;
        this.secondary = secondary;
        this.fallback = fallback;
        this.guard = guard;
        this.secondaryGuard = secondaryGuard;
        this.config = config;
        this.windows = TierWindows.from(config);
        this.normalizer = normalizer;
        Log.info("FallbackChatModel initialized with @ModelTier(\"primary\") delegate");
    }

    @Override
    public ChatResponse doChat(ChatRequest request) {
        ChatResponse response = answer(request);
        recordUsage(response);
        return response;
    }

    /** A streamed turn is left alone: its last event already carries the sum of its calls. */
    private void recordUsage(ChatResponse response) {
        AgentTurn turn = AgentTurn.current();
        TokenUsage usage = response == null ? null : response.tokenUsage();
        if (turn != null && !turn.streamed() && usage != null) {
            turn.addUsage(normalizer.normalize(usage));
        }
    }

    private ChatResponse answer(ChatRequest request) {
        ModelScope.admit();
        Optional<String> chosen = TierPin.of(request);
        if (chosen.isPresent()) {
            return pinnedCall(TierPin.removed(request, defaultRequestParameters()), chosen.get());
        }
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
        return IncompleteResponseException.check(ServedTier.answered(ServedTier.PRIMARY,
                guard.withDeadline(() -> delegate.chat(windows.forPrimary(request))), normalizer));
    }

    private ChatResponse callSecondary(ChatRequest request) {
        ModelScope.admit();
        return IncompleteResponseException.check(ServedTier.answered(ServedTier.SECONDARY,
                secondaryGuard.withDeadline(() -> secondary.chat(windows.forSecondary(request))), normalizer));
    }

    private ChatResponse ollama(ChatRequest request) {
        ModelScope.admit();
        return IncompleteResponseException
                .check(ServedTier.answered(ServedTier.FALLBACK, fallback.chat(windows.forFallback(request)),
                        normalizer));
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
