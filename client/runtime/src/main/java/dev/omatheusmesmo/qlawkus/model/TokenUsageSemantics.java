package dev.omatheusmesmo.qlawkus.model;

import dev.langchain4j.model.output.TokenUsage;

/**
 * Says how a provider's {@link TokenUsage} type counts cached and thinking tokens relative to its input and output
 * totals. Upstream's {@code CacheTokenUsageResolver} extracts cache reads and cache writes, but does not say whether
 * they sit inside {@link TokenUsage#inputTokenCount()} or beside it.
 *
 * <ul>
 * <li>OpenAI-compatible ({@code OpenAiTokenUsage}): cached tokens and cache writes are inside input; reasoning tokens
 * are inside output.</li>
 * <li>Anthropic ({@code AnthropicTokenUsage}): cache reads and cache writes are beside input; thinking tokens are
 * inside output.</li>
 * <li>Google AI Gemini ({@code GoogleAiGeminiTokenUsage}): cached tokens are inside input; thinking tokens are beside
 * output.</li>
 * </ul>
 */
public interface TokenUsageSemantics {

    boolean supports(TokenUsage usage);

    /** Whether cache reads and cache writes are counted beside {@link TokenUsage#inputTokenCount()}. */
    default boolean cacheBesideInput() {
        return false;
    }

    /** Cache write tokens when upstream's {@code CacheTokenUsageExtractor} returns {@code null} for them. */
    default Integer cacheWriteTokens(TokenUsage usage) {
        return null;
    }

    /** Thinking or reasoning tokens reported by {@code usage}, or {@code null} when absent. */
    default Integer thinkingTokens(TokenUsage usage) {
        return null;
    }

    /** Whether {@link #thinkingTokens(TokenUsage)} is counted beside {@link TokenUsage#outputTokenCount()}. */
    default boolean thinkingBesideOutput() {
        return false;
    }
}
