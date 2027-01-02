package dev.omatheusmesmo.qlawkus.model;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.model.output.TokenUsage;
import io.quarkiverse.langchain4j.cost.CacheTokenUsage;
import io.quarkiverse.langchain4j.cost.CacheTokenUsageResolver;
import io.quarkiverse.langchain4j.openai.common.runtime.OpenAiCacheTokenUsageExtractor;
import io.quarkus.arc.All;

/**
 * Normalizes provider {@link TokenUsage} instances in one place using quarkus-langchain4j's
 * {@link CacheTokenUsageResolver} plus any {@link TokenUsageSemantics} beans on the classpath.
 *
 * <p>
 * Anthropic puts cache reads and cache writes beside {@code inputTokenCount()}; Gemini puts thinking tokens beside
 * {@code outputTokenCount()}. Normalization turns both into the single convention where cached reads and writes are
 * inside {@code inputTokens} and thinking tokens are inside {@code outputTokens}.
 */
@ApplicationScoped
public class TokenUsageNormalizer {

    private static final TokenUsageNormalizer DEFAULTS = new TokenUsageNormalizer(
            new CacheTokenUsageResolver(List.of(new OpenAiCacheTokenUsageExtractor())),
            List.of(new OpenAiTokenUsageSemantics()));

    private final CacheTokenUsageResolver cacheResolver;
    private final List<TokenUsageSemantics> semantics;

    @Inject
    public TokenUsageNormalizer(CacheTokenUsageResolver cacheResolver, @All List<TokenUsageSemantics> semantics) {
        this.cacheResolver = cacheResolver;
        this.semantics = semantics == null ? List.of() : List.copyOf(semantics);
    }

    /** Default normalizer for OpenAI-compatible usage outside CDI (such as unit tests). */
    public static TokenUsageNormalizer defaults() {
        return DEFAULTS;
    }

    public NormalizedTokenUsage normalize(TokenUsage usage) {
        if (usage == null) {
            return NormalizedTokenUsage.EMPTY;
        }
        TokenUsageSemantics match = semanticsOf(usage);
        CacheTokenUsage cache = cacheResolver.resolve(usage);
        boolean unknownCache = match == null && isZeroPair(cache);
        Integer cachedRead = unknownCache ? null : cache.cacheReadInputTokens();
        Integer cacheWrite = unknownCache ? null : cache.cacheCreationInputTokens();
        if (cacheWrite == null && match != null) {
            cacheWrite = match.cacheWriteTokens(usage);
        }
        Integer input = usage.inputTokenCount();
        if (match != null && match.cacheBesideInput()) {
            input = addNonNull(input, cachedRead, cacheWrite);
        }
        Integer thinking = match == null ? null : match.thinkingTokens(usage);
        Integer output = usage.outputTokenCount();
        if (match != null && match.thinkingBesideOutput()) {
            output = addNonNull(output, thinking);
        }
        return new NormalizedTokenUsage(input, cachedRead, cacheWrite, output, thinking);
    }

    /**
     * Every token of a call, cached and thinking ones included, never below the total the provider reports. Zero when
     * it reports none.
     */
    public int total(TokenUsage usage) {
        NormalizedTokenUsage normalized = normalize(usage);
        int counted = orZero(normalized.inputTokens()) + orZero(normalized.outputTokens());
        return usage == null ? counted : Math.max(counted, orZero(usage.totalTokenCount()));
    }

    private static int orZero(Integer tokens) {
        return tokens == null ? 0 : tokens;
    }

    private TokenUsageSemantics semanticsOf(TokenUsage usage) {
        for (TokenUsageSemantics candidate : semantics) {
            if (candidate.supports(usage)) {
                return candidate;
            }
        }
        return null;
    }

    private static boolean isZeroPair(CacheTokenUsage cache) {
        return cache != null && Integer.valueOf(0).equals(cache.cacheReadInputTokens())
                && Integer.valueOf(0).equals(cache.cacheCreationInputTokens());
    }

    private static Integer addNonNull(Integer base, Integer... extras) {
        int sum = base == null ? 0 : base;
        boolean seen = base != null;
        for (Integer extra : extras) {
            if (extra != null) {
                sum += extra;
                seen = true;
            }
        }
        return seen ? sum : null;
    }
}
