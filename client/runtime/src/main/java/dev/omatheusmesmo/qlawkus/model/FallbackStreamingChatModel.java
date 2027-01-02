package dev.omatheusmesmo.qlawkus.model;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;

import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Alternative;
import jakarta.inject.Inject;

import dev.langchain4j.model.chat.Capability;
import dev.langchain4j.model.chat.StreamingChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.ChatRequestParameters;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.chat.response.CompleteToolCall;
import dev.langchain4j.model.chat.response.PartialResponse;
import dev.langchain4j.model.chat.response.PartialResponseContext;
import dev.langchain4j.model.chat.response.PartialThinking;
import dev.langchain4j.model.chat.response.PartialThinkingContext;
import dev.langchain4j.model.chat.response.PartialToolCall;
import dev.langchain4j.model.chat.response.PartialToolCallContext;
import dev.langchain4j.model.chat.response.StreamingChatResponseHandler;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.quarkus.logging.Log;

/**
 * The streaming counterpart of {@link FallbackChatModel}, and the one that carries the traffic: the
 * agent's {@code chat} method returns a {@code Multi}, so SSE and every messaging adapter arrive
 * here. Shares {@link PrimaryChatGuard} with {@link FallbackChatModel} - same completions endpoint,
 * so a primary outage detected on either transport opens the one breaker for both.
 *
 * <p>
 * {@code StreamingChatModel.doChat} is callback-based, not blocking, so each attempt is bridged
 * through a {@link CompletableFuture} that {@link #runBridged} resolves from the handler callbacks -
 * that is what lets a callback API sit underneath a guard built around a blocking {@code Supplier}.
 * Partial tokens are forwarded to the real downstream handler as they arrive, live, not buffered
 * until the guard decides the call succeeded; once any partial has been sent, a later error can no
 * longer be retried or silently swapped for the fallback's answer without duplicating or reordering
 * tokens already visible to the user, so {@link #runBridged} resolves the future normally instead of
 * exceptionally in that case - the guard sees a completed attempt, not a failure, and stops.
 *
 * <p>
 * The tiers match {@link FallbackChatModel}: primary, then the same-provider secondary behind its
 * own {@link SecondaryChatGuard} when enabled, then the Ollama fallback.
 *
 * <p>
 * With the fallback disabled the call is bridged the same way, with no retry or fallback around
 * it, so the primary's outcome still reaches readiness (see {@link PermanentFailures}).
 *
 * <p>
 * Delegates are called through {@code chat()} rather than {@code doChat()} for the same reason
 * given on {@link FallbackChatModel}: {@code chat()} is what wraps the call in the model's
 * {@code listeners()}, and going straight to {@code doChat()} silently drops every meter, cost
 * estimate and span quarkus-langchain4j attaches there.
 */
@Alternative
@Priority(1)
@ApplicationScoped
public class FallbackStreamingChatModel implements StreamingChatModel {

    private final StreamingChatModel delegate;
    private final StreamingChatModel secondary;
    private final StreamingChatModel fallback;
    private final PrimaryChatGuard guard;
    private final SecondaryChatGuard secondaryGuard;
    private final ModelFallbackConfig config;
    private final TierWindows windows;

    @Inject
    public FallbackStreamingChatModel(
            @ModelTier("primary") StreamingChatModel delegate,
            @ModelTier("secondary") StreamingChatModel secondary,
            @ModelTier("fallback") StreamingChatModel fallback,
            PrimaryChatGuard guard,
            SecondaryChatGuard secondaryGuard,
            ModelFallbackConfig config) {
        this.delegate = delegate;
        this.secondary = secondary;
        this.fallback = fallback;
        this.guard = guard;
        this.secondaryGuard = secondaryGuard;
        this.config = config;
        this.windows = TierWindows.from(config);
        Log.info("FallbackStreamingChatModel initialized with @ModelTier(\"primary\") delegate");
    }

    @Override
    public void doChat(ChatRequest request, StreamingChatResponseHandler handler) {
        AtomicBoolean partialSent = new AtomicBoolean(false);
        try {
            Optional<String> chosen = TierPin.of(request);
            if (chosen.isPresent()) {
                pinnedCall(TierPin.removed(request, defaultRequestParameters()), handler, partialSent, chosen.get());
                return;
            }
            if (!config.fallbackEnabled()) {
                guard.callPrimaryOnly(
                        () -> runBridged(delegate, windows.forPrimary(request), handler, partialSent, ServedTier.PRIMARY));
                return;
            }
            String next = config.secondaryEnabled() ? AgentMeters.TIER_SECONDARY : AgentMeters.TIER_FALLBACK;
            guard.call(
                    () -> runBridged(delegate, windows.forPrimary(request), handler, partialSent, ServedTier.PRIMARY),
                    next,
                    () -> afterPrimary(request, handler, partialSent));
        } catch (RuntimeException e) {
            if (!partialSent.get()) {
                handler.onError(e);
            }
            // else: runBridged already forwarded onError to handler before resolving the future
            // normally, precisely so the guard would not see a failure and retry into it.
        }
    }

    /**
     * A turn pinned to one tier gets that tier and no other: a failure is the turn's failure, not a switch to
     * the next tier, because the owner chose the model.
     */
    private ChatResponse pinnedCall(ChatRequest request, StreamingChatResponseHandler handler,
            AtomicBoolean partialSent, String tier) {
        return switch (tier) {
            case ServedTier.PRIMARY -> guard.callPrimaryOnly(
                    () -> runBridged(delegate, windows.forPrimary(request), handler, partialSent, ServedTier.PRIMARY));
            case ServedTier.SECONDARY -> {
                if (!config.secondaryEnabled()) {
                    throw new IllegalStateException("The secondary model tier is not configured.");
                }
                yield secondaryGuard.call(
                        () -> runBridged(secondary, windows.forSecondary(request), handler, partialSent,
                                ServedTier.SECONDARY),
                        () -> {
                            throw new IllegalStateException(
                                    "The pinned secondary model tier failed and does not fall back.");
                        });
            }
            case ServedTier.FALLBACK -> ollama(request, handler, partialSent);
            default -> throw new IllegalArgumentException("Unknown model tier: " + tier);
        };
    }

    private ChatResponse afterPrimary(ChatRequest request, StreamingChatResponseHandler handler,
            AtomicBoolean partialSent) {
        if (!config.secondaryEnabled()) {
            return ollama(request, handler, partialSent);
        }
        return secondaryGuard.call(
                () -> runBridged(secondary, windows.forSecondary(request), handler, partialSent,
                        ServedTier.SECONDARY),
                () -> ollama(request, handler, partialSent));
    }

    private ChatResponse ollama(ChatRequest request, StreamingChatResponseHandler handler,
            AtomicBoolean partialSent) {
        return runBridged(fallback, windows.forFallback(request), handler, partialSent, ServedTier.FALLBACK);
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
     * Bridges one callback-based {@code model.chat(request, ...)} attempt into a blocking call the
     * guard can retry: every event is forwarded to {@code downstream} live, and the returned future
     * settles once the model calls {@code onCompleteResponse} or {@code onError}.
     */
    private static ChatResponse runBridged(StreamingChatModel model, ChatRequest request,
            StreamingChatResponseHandler downstream, AtomicBoolean partialSent, String tier) {
        CompletableFuture<ChatResponse> future = new CompletableFuture<>();
        AtomicBoolean textSent = new AtomicBoolean(false);
        StreamingChatResponseHandler bridge = new StreamingChatResponseHandler() {

            @Override
            public void onPartialResponse(String partial) {
                partialSent.set(true);
                if (partial != null && !partial.isBlank()) {
                    textSent.set(true);
                }
                downstream.onPartialResponse(partial);
            }

            @Override
            public void onPartialResponse(PartialResponse partial, PartialResponseContext context) {
                partialSent.set(true);
                if (partial != null && partial.text() != null && !partial.text().isBlank()) {
                    textSent.set(true);
                }
                downstream.onPartialResponse(partial, context);
            }

            @Override
            public void onPartialThinking(PartialThinking thinking) {
                downstream.onPartialThinking(thinking);
            }

            @Override
            public void onPartialThinking(PartialThinking thinking, PartialThinkingContext context) {
                downstream.onPartialThinking(thinking, context);
            }

            @Override
            public void onPartialToolCall(PartialToolCall partialToolCall) {
                downstream.onPartialToolCall(partialToolCall);
            }

            @Override
            public void onPartialToolCall(PartialToolCall partialToolCall, PartialToolCallContext context) {
                downstream.onPartialToolCall(partialToolCall, context);
            }

            @Override
            public void onCompleteToolCall(CompleteToolCall completeToolCall) {
                downstream.onCompleteToolCall(completeToolCall);
            }

            @Override
            public void onCompleteResponse(ChatResponse response) {
                ChatResponse answered = ServedTier.answered(tier, response);
                try {
                    IncompleteResponseException.check(answered, textSent.get());
                } catch (IncompleteResponseException incomplete) {
                    onError(incomplete);
                    return;
                }
                downstream.onCompleteResponse(answered);
                future.complete(answered);
            }

            @Override
            public void onError(Throwable error) {
                if (partialSent.get()) {
                    Log.warnf("Streaming error after partial response committed — cannot retry, forwarding error");
                    downstream.onError(error);
                    future.complete(null);
                } else {
                    future.completeExceptionally(error);
                }
            }
        };

        try {
            model.chat(request, bridge);
        } catch (RuntimeException e) {
            future.completeExceptionally(e);
        }

        try {
            return future.join();
        } catch (CompletionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new RuntimeException(cause);
        }
    }
}
