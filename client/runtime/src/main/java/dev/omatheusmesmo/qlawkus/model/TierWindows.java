package dev.omatheusmesmo.qlawkus.model;

import dev.langchain4j.model.chat.request.ChatRequest;
import io.quarkus.logging.Log;
import java.util.OptionalInt;
import org.eclipse.microprofile.config.ConfigProvider;

/**
 * The context window of each chat tier, and the one place where a request is fitted to it, so that a call is measured
 * the same way whether it streams or not. A tier without a window takes the request as it is.
 */
record TierWindows(OptionalInt primary, OptionalInt secondary, OptionalInt fallback) {

    private static final String OLLAMA_NUM_CTX =
            "quarkus.langchain4j.ollama.\"fallback\".chat-model.model-options.num-ctx";

    static TierWindows from(ModelFallbackConfig config) {
        ModelFallbackConfig.ContextWindow windows = config.contextWindow();
        if (windows == null) {
            return new TierWindows(OptionalInt.empty(), OptionalInt.empty(), ollamaNumCtx());
        }
        return new TierWindows(windows.primary(), windows.secondary(),
                windows.fallback().isPresent() ? windows.fallback() : ollamaNumCtx());
    }

    ChatRequest forPrimary(ChatRequest request) {
        return fitted(request, ServedTier.PRIMARY, primary);
    }

    ChatRequest forSecondary(ChatRequest request) {
        return fitted(FallbackRequests.forFallback(request), ServedTier.SECONDARY, secondary);
    }

    ChatRequest forFallback(ChatRequest request) {
        return fitted(FallbackChatModel.sanitizeForOllama(request), ServedTier.FALLBACK, fallback);
    }

    /**
     * A cut is logged with the numbers only, never the text, since the text is the owner's conversation and what
     * tools read.
     */
    private static ChatRequest fitted(ChatRequest request, String tier, OptionalInt window) {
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

    private static OptionalInt ollamaNumCtx() {
        return ConfigProvider.getConfig()
                .getOptionalValue(OLLAMA_NUM_CTX, Integer.class)
                .map(OptionalInt::of)
                .orElse(OptionalInt.empty());
    }
}
