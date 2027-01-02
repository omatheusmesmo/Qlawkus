package dev.omatheusmesmo.qlawkus.usage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.config.CostConfig;

class UsageToolTest {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 15);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2027-01-15T12:00:00Z"), ZoneOffset.UTC);

    @Test
    void returnsTotalsAndLinesSortedByDayTierAndOrigin() {
        UsageLog log = memoryLog(Map.of(
                new UsageKey(LocalDate.of(2027, 1, 10), "primary", UsageOrigin.CHAT),
                new UsageTotals(4, 1, 1000, 200, 300, 3, new BigDecimal("0.1250")),
                new UsageKey(LocalDate.of(2027, 1, 14), "secondary", UsageOrigin.CREW),
                new UsageTotals(2, 0, 500, 0, 100, 2, new BigDecimal("0.0200"))));
        UsageTool tool = tool(log, "USD");

        String result = tool.readUsage("2027-01-01", "2027-01-15");

        assertTrue(result.contains("Usage 2027-01-01 to 2027-01-15 (UTC, USD)"), result);
        assertTrue(result.contains("Total: calls=6, noUsage=1, input=1500, cached=200, output=400, priced=5, cost=0.1450"),
                result);
        assertTrue(result.contains(
                "2027-01-10 | primary | chat | calls=4 | noUsage=1 | input=1000 | cached=200 | output=300 | priced=3 | cost=0.1250"),
                result);
        assertTrue(result.contains(
                "2027-01-14 | secondary | crew | calls=2 | noUsage=0 | input=500 | cached=0 | output=100 | priced=2 | cost=0.0200"),
                result);
    }

    @Test
    void defaultsToLastThirtyDaysAndShowsUnpricedCostAsNone() {
        UsageLog log = memoryLog(Map.of(
                new UsageKey(TODAY, "fallback", UsageOrigin.MAINTENANCE),
                new UsageTotals(1, 0, 80, 0, 20, 0, BigDecimal.ZERO),
                new UsageKey(TODAY.minusDays(40), "primary", UsageOrigin.CHAT),
                new UsageTotals(9, 0, 900, 0, 100, 0, BigDecimal.ZERO)));
        UsageTool tool = tool(log, "EUR");

        String result = tool.readUsage(null, null);

        assertTrue(result.contains("Usage 2026-12-17 to 2027-01-15 (UTC, EUR)"), result);
        assertTrue(result.contains("cost=none"), result);
        assertTrue(result.contains("fallback | maintenance"), result);
        assertFalse(result.contains("2026-12-06"), result);
    }

    @Test
    void reportsEmptyRangeAndRefusesInvalidDatesOrRanges() {
        UsageTool tool = tool(memoryLog(Map.of()), "USD");

        assertTrue(tool.readUsage("2027-01-01", "2027-01-02").contains("No usage recorded"), "empty");
        assertTrue(tool.readUsage("yesterday", "2027-01-02").contains("2027-01-31"), "bad date");
        assertTrue(tool.readUsage("2027-01-10", "2027-01-02").contains("1 to 366 days"), "reversed");
        assertTrue(tool.readUsage("2025-01-01", "2027-01-01").contains("1 to 366 days"), "too wide");
    }

    @Test
    void truncatesVeryLargeListingsAndNamesHowManyLinesWereOmitted() {
        SortedMap<UsageKey, UsageTotals> many = new TreeMap<>();
        for (int day = 0; day < 200; day++) {
            LocalDate date = LocalDate.of(2026, 7, 1).plusDays(day);
            many.put(new UsageKey(date, "primary", UsageOrigin.CHAT),
                    new UsageTotals(1, 0, 100, 0, 50, 1, new BigDecimal("0.0100")));
        }
        UsageTool tool = tool(memoryLog(many), "USD");

        String result = tool.readUsage("2026-07-01", "2027-01-16");

        assertTrue(result.length() <= UsageTool.MAX_OUTPUT_CHARS, "length=" + result.length());
        assertTrue(result.contains("lines omitted"), result);
        assertEquals(200, many.size());
    }

    private static UsageTool tool(UsageLog log, String currency) {
        CostConfig cost = new CostConfig() {
            @Override
            public boolean enabled() {
                return false;
            }

            @Override
            public String currency() {
                return currency;
            }

            @Override
            public BigDecimal inputPerMillion() {
                return BigDecimal.ZERO;
            }

            @Override
            public Optional<BigDecimal> cachedInputPerMillion() {
                return Optional.empty();
            }

            @Override
            public Optional<BigDecimal> cacheWriteInputPerMillion() {
                return Optional.empty();
            }

            @Override
            public BigDecimal outputPerMillion() {
                return BigDecimal.ZERO;
            }

            @Override
            public Map<String, ModelPrice> models() {
                return Map.of();
            }
        };
        UsageRecorder recorder = new UsageRecorder(log, new AgentDeliveryContext(), CLOCK, Runnable::run, null, cost);
        return new UsageTool(recorder, "UTC", currency);
    }

    private static UsageLog memoryLog(Map<UsageKey, UsageTotals> entries) {
        SortedMap<UsageKey, UsageTotals> stored = new TreeMap<>(entries);
        return new UsageLog() {
            @Override
            public void add(Map<UsageKey, UsageTotals> increments) {
                stored.putAll(increments);
            }

            @Override
            public SortedMap<UsageKey, UsageTotals> between(LocalDate from, LocalDate to) {
                SortedMap<UsageKey, UsageTotals> found = new TreeMap<>();
                stored.forEach((key, value) -> {
                    if (!key.day().isBefore(from) && !key.day().isAfter(to)) {
                        found.put(key, value);
                    }
                });
                return found;
            }
        };
    }
}
