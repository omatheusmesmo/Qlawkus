package dev.omatheusmesmo.qlawkus.usage;

import java.math.BigDecimal;

/**
 * Sums of model calls. The token counts are the ones the model returned, with {@code cachedInputTokens} a part of
 * {@code inputTokens}. The cost is an estimate from prices.
 *
 * @param calls the calls a model answered
 * @param callsWithoutUsage the answers that said nothing about tokens, so the counts miss them
 * @param pricedCalls the calls that are in {@code estimatedCost}
 */
public record UsageTotals(long calls, long callsWithoutUsage, long inputTokens, long cachedInputTokens, long outputTokens,
        long pricedCalls, BigDecimal estimatedCost) {

    public static final UsageTotals ZERO = new UsageTotals(0, 0, 0, 0, 0, 0, BigDecimal.ZERO);

    public UsageTotals plus(UsageTotals other) {
        return new UsageTotals(calls + other.calls, callsWithoutUsage + other.callsWithoutUsage,
                inputTokens + other.inputTokens, cachedInputTokens + other.cachedInputTokens,
                outputTokens + other.outputTokens, pricedCalls + other.pricedCalls,
                estimatedCost.add(other.estimatedCost));
    }
}
