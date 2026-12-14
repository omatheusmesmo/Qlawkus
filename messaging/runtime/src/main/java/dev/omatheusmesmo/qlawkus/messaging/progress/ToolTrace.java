package dev.omatheusmesmo.qlawkus.messaging.progress;

import java.util.List;

/**
 * Every tool call of one turn as the status message rendered it, oldest first, and how many older calls
 * the bounded history no longer holds. Tool results never enter it.
 */
public record ToolTrace(List<String> lines, int earlier) {

    public ToolTrace {
        lines = List.copyOf(lines);
    }
}
