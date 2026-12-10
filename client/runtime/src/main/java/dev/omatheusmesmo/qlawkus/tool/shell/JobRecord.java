package dev.omatheusmesmo.qlawkus.tool.shell;

import java.time.Instant;

/**
 * What a job leaves on disk next to its output so a restart can still answer for it: who started it, what it was,
 * how it ended and how much of its output was dropped, which keeps the offsets of the output file meaningful.
 * The command and label are the redacted ones.
 */
record JobRecord(
        String id,
        String owner,
        String label,
        String command,
        Instant startedAt,
        Instant endedAt,
        String state,
        Integer exitCode,
        String message,
        long dropped) {
}
