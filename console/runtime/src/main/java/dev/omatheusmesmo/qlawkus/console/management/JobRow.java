package dev.omatheusmesmo.qlawkus.console.management;

import io.quarkus.qute.TemplateData;

/**
 * One background job in the console: what it is, how it stands and whether it can still be stopped.
 */
@TemplateData
public record JobRow(
        String id,
        String label,
        String command,
        String state,
        String stateTone,
        String elapsed,
        String output,
        boolean running,
        String message
) {
}
