package dev.omatheusmesmo.qlawkus.tools.selfobserve;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import tools.jackson.databind.JsonNode;

/**
 * Renders a Loki {@code query_range} response. Log streams are merged into one list, newest first,
 * one entry per line: control characters (newlines included) are flattened so a log line cannot
 * pose as a line of the tool's own output, and each line is cut to {@link #MAX_LINE_CHARS} so a
 * single entry cannot take the whole output budget. A metric query (a matrix) renders like
 * Prometheus.
 */
final class LokiResults {

    static final int MAX_LINE_CHARS = 1000;
    private static final List<String> LEVEL_LABELS = List.of("level", "detected_level",
            "severity_text");
    private static final String EMPTY_STREAMS_GUIDANCE = """
            (no matching log lines for this LogQL query in this window)
            Zero matching lines does not mean the agent was idle: heartbeat, crews, scheduled tasks, \
            and routines also log "Agent turn" and "Tool call" lines.
            Try broadening the label selector to {service_name=~".+"} |= "Agent turn" in case \
            service_name differs from qlawkus-app.
            If queryMetrics shows activity while Loki returns nothing, OTLP log export may be disabled \
            or unreachable (quarkus.otel.sdk.disabled=false and a reachable collector are required).""";

    private LokiResults() {
    }

    static Rendering render(JsonNode root, int maxResults) {
        JsonNode data = root.path("data");
        if (!data.path("resultType").asString().equals("streams")) {
            return PrometheusResults.render("Loki", root, maxResults);
        }
        List<Entry> entries = new ArrayList<>();
        for (JsonNode stream : data.path("result")) {
            String level = level(stream.path("stream"));
            for (JsonNode value : stream.path("values")) {
                entries.add(new Entry(value.path(0).asLong(), level, value.path(1).asString("")));
            }
        }
        entries.sort(Comparator.comparingLong(Entry::nanos).reversed());
        List<String> lines = entries.stream().limit(maxResults)
                .map(entry -> instant(entry.nanos())
                        + (entry.level().isEmpty() ? "" : " [" + entry.level() + "]")
                        + " " + Rendering.flatten(entry.line(), MAX_LINE_CHARS))
                .toList();
        String summary = "Loki: " + entries.size() + " lines, newest first."
                + Rendering.omitted(entries.size(), lines.size(), "lines");
        return new Rendering(summary,
                entries.isEmpty() ? EMPTY_STREAMS_GUIDANCE : String.join("\n", lines));
    }

    private static String level(JsonNode labels) {
        for (String label : LEVEL_LABELS) {
            String value = labels.path(label).asString("");
            if (!value.isBlank()) {
                return Rendering.flatten(value, 20);
            }
        }
        return "";
    }

    private static String instant(long nanos) {
        return Instant.ofEpochSecond(nanos / 1_000_000_000L, nanos % 1_000_000_000L).toString();
    }

    private record Entry(long nanos, String level, String line) {
    }
}
