package dev.omatheusmesmo.qlawkus.usage;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

/** The totals of one day as JSON, through the tree model so that a native image needs no registration. */
final class UsageJson {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private UsageJson() {
    }

    static String write(Map<UsageKey, UsageTotals> day) {
        ArrayNode rows = JSON.createArrayNode();
        day.forEach((key, totals) -> rows.addObject().put("tier", key.tier()).put("origin", key.origin().name())
                .put("calls", totals.calls()).put("callsWithoutUsage", totals.callsWithoutUsage())
                .put("inputTokens", totals.inputTokens()).put("cachedInputTokens", totals.cachedInputTokens())
                .put("cacheWriteInputTokens", totals.cacheWriteInputTokens())
                .put("outputTokens", totals.outputTokens()).put("thinkingTokens", totals.thinkingTokens())
                .put("pricedCalls", totals.pricedCalls())
                .put("estimatedCost", totals.estimatedCost().toPlainString()));
        return JSON.writeValueAsString(rows);
    }

    static SortedMap<UsageKey, UsageTotals> read(LocalDate day, String text) {
        SortedMap<UsageKey, UsageTotals> rows = new TreeMap<>();
        for (JsonNode row : JSON.readTree(text)) {
            rows.put(new UsageKey(day, row.required("tier").stringValue(),
                    UsageOrigin.valueOf(row.required("origin").stringValue())),
                    new UsageTotals(row.required("calls").longValue(), row.required("callsWithoutUsage").longValue(),
                            row.required("inputTokens").longValue(), row.required("cachedInputTokens").longValue(),
                            optionalLong(row, "cacheWriteInputTokens"),
                            row.required("outputTokens").longValue(), optionalLong(row, "thinkingTokens"),
                            row.required("pricedCalls").longValue(),
                            new BigDecimal(row.required("estimatedCost").stringValue())));
        }
        return rows;
    }

    private static long optionalLong(JsonNode row, String field) {
        JsonNode value = row.get(field);
        return value == null || value.isNull() ? 0L : value.longValue();
    }
}
