package dev.omatheusmesmo.qlawkus.console.management;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.usage.UsageKey;
import dev.omatheusmesmo.qlawkus.usage.UsageOrigin;
import dev.omatheusmesmo.qlawkus.usage.UsageTotals;

class UsageViewTest {

    private static final YearMonth JANUARY = YearMonth.of(2027, 1);
    private static final LocalDate FIRST = LocalDate.of(2027, 1, 1);

    @Test
    void sumsTheMonthAndListsTheNewestDayFirst() {
        UsageView view = view(Map.of(
                new UsageKey(FIRST, "primary", UsageOrigin.CHAT), totals(3, 0, 1_200_000, 3, "1.5"),
                new UsageKey(FIRST.plusDays(1), "secondary", UsageOrigin.CHAT), totals(1, 0, 10, 1, "0.0004"),
                new UsageKey(FIRST.plusDays(1), "primary", UsageOrigin.CREW), totals(2, 0, 30, 2, "0.25")));

        assertEquals("1.75 USD", view.cost());
        assertEquals("6", view.calls());
        assertEquals("1,200,040", view.input());
        assertEquals(List.of("2027-01-02 chat secondary 0.0004", "2027-01-02 crew primary 0.2500",
                "2027-01-01 chat primary 1.5000"),
                view.rows().stream().map(row -> String.join(" ", row.day(), row.origin(), row.tier(), row.cost())).toList());
    }

    @Test
    void saysHowManyCallsTheCostAndTheCountsMiss() {
        UsageView view = view(Map.of(
                new UsageKey(FIRST, "primary", UsageOrigin.CHAT), totals(3, 1, 100, 2, "0.5"),
                new UsageKey(FIRST, "fallback", UsageOrigin.CHAT), totals(4, 0, 100, 0, "0")));

        assertEquals(5, view.withoutPrice());
        assertEquals(1, view.withoutUsage());
        assertNull(view.rows().getFirst().cost());
    }

    @Test
    void aMonthWithNoPriceAtAllHasNoCost() {
        assertNull(view(Map.of(new UsageKey(FIRST, "fallback", UsageOrigin.CHAT), totals(4, 0, 100, 0, "0"))).cost());
        assertNull(view(Map.of()).cost());
    }

    @Test
    void showsCacheWritesAndThinkingTokensWhenPresent() {
        UsageView view = view(Map.of(
                new UsageKey(FIRST, "primary", UsageOrigin.CHAT),
                new UsageTotals(2, 0, 1_100, 800, 200, 500, 300, 2, new BigDecimal("1.25"))));

        assertEquals("200", view.cacheWrite());
        assertEquals("300", view.thinking());
        assertEquals("200", view.rows().getFirst().cacheWrite());
        assertEquals("300", view.rows().getFirst().thinking());
    }

    @Test
    void onlyAPastMonthHasANextOne() {
        assertNull(view(Map.of()).next());
        assertEquals("2026-12", view(Map.of()).previous());
        UsageView past = UsageView.of(YearMonth.of(2026, 12), JANUARY, new TreeMap<>(), "USD", new BigDecimal("50"));
        assertEquals("2027-01", past.next());
        assertNull(past.limit());
    }

    private static UsageView view(Map<UsageKey, UsageTotals> lines) {
        return UsageView.of(JANUARY, JANUARY, new TreeMap<>(lines), "USD", new BigDecimal("50"));
    }

    private static UsageTotals totals(long calls, long withoutUsage, long input, long priced, String cost) {
        return new UsageTotals(calls, withoutUsage, input, 0, 5, priced, new BigDecimal(cost));
    }
}
