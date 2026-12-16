package dev.omatheusmesmo.qlawkus.dto;

import java.util.List;

/**
 * A page of a session's transcript, oldest first. {@code before} is the cursor for the next older page, or
 * null when this page starts at the first stored message. {@code compacted} is true when a compaction summary
 * stands in for older turns, and {@code truncated} when the retention cap may have dropped older ones.
 */
public record SessionMessagesPage(
        String sessionId,
        List<SessionMessage> messages,
        Integer before,
        boolean compacted,
        boolean truncated) {
}
