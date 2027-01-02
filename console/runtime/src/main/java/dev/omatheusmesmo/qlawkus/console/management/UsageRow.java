package dev.omatheusmesmo.qlawkus.console.management;

import dev.omatheusmesmo.qlawkus.usage.UsageKey;
import dev.omatheusmesmo.qlawkus.usage.UsageTotals;

/**
 * One line of the usage page.
 *
 * @param cost null when no call in the line had a price
 */
record UsageRow(String day, String origin, String tier, String calls, String input, String cached, String cacheWrite,
        String output, String thinking, String cost) {

    private static final int DECIMALS = 4;

    static UsageRow of(UsageKey key, UsageTotals totals) {
        return new UsageRow(key.day().toString(), key.origin().label(), key.tier(), UsageView.count(totals.calls()),
                UsageView.count(totals.inputTokens()), UsageView.count(totals.cachedInputTokens()),
                UsageView.count(totals.cacheWriteInputTokens()), UsageView.count(totals.outputTokens()),
                UsageView.count(totals.thinkingTokens()),
                totals.pricedCalls() == 0 ? null : UsageView.amount(totals.estimatedCost(), DECIMALS));
    }
}
