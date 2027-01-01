package dev.omatheusmesmo.qlawkus.dto;

/**
 * How a project verification ended.
 *
 * @param outcome {@code passed}, {@code failed}, {@code timed_out}, {@code not_run} or {@code unknown_project}
 * @param summary the end of the command's output, with secrets masked
 */
public record VerificationResult(String project, String command, String outcome, int exitCode, long durationMs,
        String summary) {
}
