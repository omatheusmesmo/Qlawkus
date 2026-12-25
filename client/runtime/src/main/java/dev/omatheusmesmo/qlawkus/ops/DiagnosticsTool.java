package dev.omatheusmesmo.qlawkus.ops;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;

/**
 * Exposes the live {@link StartupReport} subsystem status and remediation actions to the model as a read-only tool
 * without requiring an external telemetry stack.
 */
@QlawTool
@ApplicationScoped
public class DiagnosticsTool {

    public static final String TOOL_NAME = "checkMyHealth";
    static final int MAX_OUTPUT_CHARS = 8_000;
    private static final String TRUNCATED_SUFFIX = "\n[truncated]";
    private static final Comparator<DiagnosticLine> BY_SEVERITY_AND_SUBSYSTEM = Comparator
            .comparing((DiagnosticLine line) -> line.severity() == DiagnosticLine.Severity.DEGRADED ? 0 : 1)
            .thenComparing(DiagnosticLine::subsystem);

    private final StartupReport report;
    private final SecretRedactor redactor;

    @Inject
    DiagnosticsTool(StartupReport report, SecretRedactor redactor) {
        this.report = report;
        this.redactor = redactor;
    }

    @ToolAccess(AccessClass.READ)
    @Tool("Check the live health of your own subsystems (model, storage, messaging, Google, crews, heartbeat, "
            + "and enabled extensions). Call this tool before explaining why something does not work or why an "
            + "integration failed instead of guessing. Returns one line per subsystem (degraded first) with "
            + "remediation actions; repeat any reported action as written rather than inventing one.")
    public String checkMyHealth() {
        List<DiagnosticLine> sorted = report.collect().stream()
                .sorted(BY_SEVERITY_AND_SUBSYSTEM)
                .toList();
        String rendered = sorted.stream()
                .map(DiagnosticsTool::formatLine)
                .collect(Collectors.joining("\n"));
        String redacted = redactor.redact(rendered);
        if (redacted.length() <= MAX_OUTPUT_CHARS) {
            return redacted;
        }
        int keep = Math.max(0, MAX_OUTPUT_CHARS - TRUNCATED_SUFFIX.length());
        return redacted.substring(0, keep) + TRUNCATED_SUFFIX;
    }

    private static String formatLine(DiagnosticLine line) {
        StringBuilder out = new StringBuilder()
                .append(singleLine(line.subsystem()))
                .append(" | ")
                .append(line.severity().name())
                .append(" | ")
                .append(singleLine(line.summary()));
        if (line.action() != null && !line.action().isBlank()) {
            out.append(" | ").append(singleLine(line.action()));
        }
        return out.toString();
    }

    private static String singleLine(String value) {
        return value == null ? "" : value.replaceAll("[\\r\\n]+", " ").strip();
    }
}
