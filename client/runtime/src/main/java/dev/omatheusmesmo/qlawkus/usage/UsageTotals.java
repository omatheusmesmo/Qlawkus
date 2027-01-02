package dev.omatheusmesmo.qlawkus.usage;

import java.math.BigDecimal;

/**
 * Sums of model calls. Counts are normalized so {@code cachedInputTokens} and {@code cacheWriteInputTokens} are parts
 * of {@code inputTokens}, and {@code thinkingTokens} is a part of {@code outputTokens}. The cost is an estimate from
 * prices.
 *
 * @param calls the calls a model answered
 * @param callsWithoutUsage the answers that said nothing about tokens, so the counts miss them
 * @param pricedCalls the calls that are in {@code estimatedCost}
 */
public record UsageTotals(long calls, long callsWithoutUsage, long inputTokens, long cachedInputTokens,
        long cacheWriteInputTokens, long outputTokens, long thinkingTokens, long pricedCalls,
        BigDecimal estimatedCost) {

    public static final UsageTotals ZERO = new UsageTotals(0, 0, 0, 0, 0, 0, 0, 0, BigDecimal.ZERO);

    public UsageTotals(long calls, long callsWithoutUsage, long inputTokens, long cachedInputTokens,
            long outputTokens, long pricedCalls, BigDecimal estimatedCost) {
        this(calls, callsWithoutUsage, inputTokens, cachedInputTokens, 0, outputTokens, 0, pricedCalls,
                estimatedCost);
    }

    public UsageTotals plus(UsageTotals other) {
        return new UsageTotals(calls + other.calls, callsWithoutUsage + other.callsWithoutUsage,
                inputTokens + other.inputTokens, cachedInputTokens + other.cachedInputTokens,
                cacheWriteInputTokens + other.cacheWriteInputTokens, outputTokens + other.outputTokens,
                thinkingTokens + other.thinkingTokens, pricedCalls + other.pricedCalls,
                estimatedCost.add(other.estimatedCost));
    }
}
