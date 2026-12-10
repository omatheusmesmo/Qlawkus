package dev.omatheusmesmo.qlawkus.dto;

/**
 * What the agent is told about a background job: its id, label, the redacted command, where it stands
 * ({@code running}, {@code exited}, {@code killed}, {@code timed_out} or {@code refused}), the exit code once it
 * ended on its own, the time since it started, the size of its output so far and a short note when the state needs one.
 */
public record JobInfo(
        String id,
        String label,
        String command,
        String state,
        Integer exitCode,
        long elapsedMs,
        long outputBytes,
        String message
) {
}
