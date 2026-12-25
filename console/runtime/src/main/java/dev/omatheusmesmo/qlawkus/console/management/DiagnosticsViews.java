package dev.omatheusmesmo.qlawkus.console.management;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dev.omatheusmesmo.qlawkus.ops.DiagnosticLine;

/** Maps {@link DiagnosticLine} entries into sorted view rows with safe console action links. */
public final class DiagnosticsViews {

    private static final Pattern CONSOLE_PATH = Pattern
            .compile("(?:^|[\\s(`\"'])(/console(?:/[a-z-]+)?)(?=$|[\\s).,;:!?\\]}`\"'])");
    private static final Set<String> KNOWN_CONSOLE_PATHS = Set.of(
            "/console",
            "/console/chat",
            "/console/sessions",
            "/console/approvals",
            "/console/permissions",
            "/console/activity",
            "/console/specialists",
            "/console/artifacts",
            "/console/memory",
            "/console/skills",
            "/console/cognition",
            "/console/config",
            "/console/diagnostics",
            "/console/mcp",
            "/console/schedule",
            "/console/setup",
            "/console/jobs");
    private static final Pattern SETUP_WORD = Pattern.compile("\\bsetup\\b", Pattern.CASE_INSENSITIVE);
    private static final Comparator<DiagnosticLine> ORDER = Comparator
            .comparing((DiagnosticLine line) -> line.severity() != DiagnosticLine.Severity.DEGRADED)
            .thenComparing(DiagnosticLine::subsystem);

    private DiagnosticsViews() {
    }

    public static DiagnosticsSnapshot from(List<DiagnosticLine> lines) {
        if (lines == null || lines.isEmpty()) {
            return new DiagnosticsSnapshot(List.of(), 0, 0);
        }
        List<DiagnosticRow> rows = lines.stream()
                .sorted(ORDER)
                .map(DiagnosticsViews::toRow)
                .toList();
        int degraded = (int) rows.stream().filter(DiagnosticRow::degraded).count();
        return new DiagnosticsSnapshot(rows, degraded, rows.size());
    }

    private static DiagnosticRow toRow(DiagnosticLine line) {
        boolean degraded = line.severity() == DiagnosticLine.Severity.DEGRADED;
        String state = degraded ? "Degraded" : "OK";
        String summary = line.summary() == null ? "" : line.summary();
        String action = degraded ? line.action() : null;
        ActionLink link = action == null || action.isBlank() ? null : resolveLink(action);
        return new DiagnosticRow(
                line.subsystem(),
                state,
                degraded,
                summary,
                action,
                link == null ? null : link.href(),
                link == null ? null : link.label());
    }

    static ActionLink resolveLink(String action) {
        Matcher explicit = CONSOLE_PATH.matcher(action);
        if (explicit.find()) {
            String path = explicit.group(1);
            if (KNOWN_CONSOLE_PATHS.contains(path)) {
                String label = "/console".equals(path) ? "Open overview" : "Open " + path.substring("/console/".length());
                return new ActionLink(path, label);
            }
        }
        if (action.contains("/api/admin/cognition/reconcile")) {
            return new ActionLink("/console/cognition", "Open cognition");
        }
        if (action.contains("startGoogleAuthorization") || SETUP_WORD.matcher(action).find()
                || (action.contains("console") && action.contains("authorize"))) {
            return new ActionLink("/console/setup", "Open setup");
        }
        if (action.contains("qlawkus.") || action.contains("QLAWKUS_") || action.contains("LLM_")
                || action.contains("QUARKUS_")) {
            return new ActionLink("/console/config", "Open config");
        }
        return null;
    }

    record ActionLink(String href, String label) {
    }
}
