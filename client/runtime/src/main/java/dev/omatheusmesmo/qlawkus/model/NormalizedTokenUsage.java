package dev.omatheusmesmo.qlawkus.model;

/**
 * Token counts normalized so that {@code cachedInputTokens} and {@code cacheWriteInputTokens} are always parts of
 * {@code inputTokens}, and {@code thinkingTokens} is always a part of {@code outputTokens}.
 */
public record NormalizedTokenUsage(Integer inputTokens, Integer cachedInputTokens, Integer cacheWriteInputTokens,
        Integer outputTokens, Integer thinkingTokens) {

    public static final NormalizedTokenUsage EMPTY = new NormalizedTokenUsage(null, null, null, null, null);

    /** Input tokens billed at the ordinary input rate, or {@code null} when the input count is absent. */
    public Integer uncachedInputTokens() {
        if (inputTokens == null) {
            return null;
        }
        int cached = cachedInputTokens == null ? 0 : cachedInputTokens;
        int written = cacheWriteInputTokens == null ? 0 : cacheWriteInputTokens;
        return Math.max(0, inputTokens - cached - written);
    }
}
