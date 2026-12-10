package dev.omatheusmesmo.qlawkus.tool.shell;

import java.time.Duration;

/**
 * The bounds on background jobs: how many may run at once, how long one may run, how much output is kept per job
 * and how long a finished job stays listed. Built from {@code qlawkus.shell.jobs.*}.
 */
public record JobLimits(int maxRunning, Duration maxRuntime, long maxOutputBytes, Duration retention) {
}
