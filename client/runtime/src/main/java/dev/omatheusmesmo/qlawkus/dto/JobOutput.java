package dev.omatheusmesmo.qlawkus.dto;

/**
 * A bounded slice of a job's redacted output: the text, the offset it starts at, the offset to ask for next, the
 * size of the whole output so far and whether the job has ended, so the agent knows when to stop reading.
 */
public record JobOutput(
        String id,
        String text,
        long fromOffset,
        long nextOffset,
        long totalBytes,
        boolean finished,
        String message
) {
}
