package dev.omatheusmesmo.qlawkus.console.management;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.SortedMap;

import dev.omatheusmesmo.qlawkus.usage.UsageKey;
import dev.omatheusmesmo.qlawkus.usage.UsageTotals;

/**
 * What the model calls of one month used, as the usage page shows it.
 *
 * @param next the month after, or null when this is the current one
 * @param cost null when no call had a price
 * @param limit the limit per month, or null without one and for an earlier month, which another limit may have held
 * @param withoutPrice the calls that the cost misses
 * @param withoutUsage the calls that the token counts miss
 */
record UsageView(String month, String title, String previous, String next, String cost, String limit, String currency,
        String calls, String input, String cached, String cacheWrite, String output, String thinking, long withoutPrice,
        long withoutUsage, List<UsageRow> rows) {

    private static final int DECIMALS = 2;
    private static final DateTimeFormatter TITLE = DateTimeFormatter.ofPattern("MMMM uuuu", Locale.ENGLISH);
    private static final Comparator<UsageKey> NEWEST_FIRST = Comparator
            .comparing(UsageKey::day, Comparator.<LocalDate> reverseOrder())
            .thenComparing(UsageKey::origin).thenComparing(UsageKey::tier);

    static UsageView of(YearMonth month, YearMonth current, SortedMap<UsageKey, UsageTotals> lines, String currency,
            BigDecimal limit) {
        UsageTotals total = lines.values().stream().reduce(UsageTotals.ZERO, UsageTotals::plus);
        boolean now = month.equals(current);
        return new UsageView(month.toString(), TITLE.format(month), month.minusMonths(1).toString(),
                now ? null : month.plusMonths(1).toString(),
                total.pricedCalls() == 0 ? null : amount(total.estimatedCost(), DECIMALS) + " " + currency,
                now && limit != null ? amount(limit, DECIMALS) + " " + currency : null, currency,
                count(total.calls()), count(total.inputTokens()), count(total.cachedInputTokens()),
                count(total.cacheWriteInputTokens()), count(total.outputTokens()), count(total.thinkingTokens()),
                total.calls() - total.pricedCalls(), total.callsWithoutUsage(),
                lines.entrySet().stream().sorted(Map.Entry.comparingByKey(NEWEST_FIRST))
                        .map(line -> UsageRow.of(line.getKey(), line.getValue())).toList());
    }

    static String count(long number) {
        return String.format(Locale.ROOT, "%,d", number);
    }

    static String amount(BigDecimal amount, int decimals) {
        return amount.setScale(decimals, RoundingMode.HALF_UP).toPlainString();
    }
}
