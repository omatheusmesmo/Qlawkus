package dev.omatheusmesmo.qlawkus.dto;

import java.util.List;

/**
 * Redacted output snapshot for a read-only watcher of an interactive terminal session.
 * {@code droppedLines} reports how many lines before {@code offset} were already evicted by the rolling buffer.
 */
public record WatchedSessionOutput(List<String> lines, int nextOffset, int droppedLines, String status) {
}
