package dev.omatheusmesmo.qlawkus.model;

import dev.langchain4j.model.openai.OpenAiTokenUsage;
import dev.langchain4j.model.output.TokenUsage;

/**
 * The input tokens a provider served from its prompt cache, for the usage types that count them inside the input.
 *
 * <p>
 * Every provider kind answers with {@link OpenAiTokenUsage}, where the cached tokens are a part of
 * {@link TokenUsage#inputTokenCount()}. Upstream's {@code CacheTokenUsageExtractor} reads more providers but does not
 * say whether its count is inside the input or beside it (Anthropic's is beside it), and a price needs to know, so
 * only the type whose meaning is known is read here.
 */
public final class CachedInputTokens {

    private CachedInputTokens() {
    }

    /** The cached part of the input, or {@code null} when the provider did not report one. */
    public static Integer of(TokenUsage usage) {
        if (usage instanceof OpenAiTokenUsage openAi && openAi.inputTokensDetails() != null) {
            return openAi.inputTokensDetails().cachedTokens();
        }
        return null;
    }
}
