package dev.omatheusmesmo.qlawkus.console.management;

import io.quarkus.qute.TemplateData;

/**
 * One interactive terminal session in the console: read-only metadata and whether it can be watched live.
 */
@TemplateData
public record TerminalRow(
        String sessionId,
        String command,
        String status,
        String statusTone,
        TimeLabel lastActivity) {
}
