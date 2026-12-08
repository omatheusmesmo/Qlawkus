package dev.omatheusmesmo.qlawkus.heartbeat;

import java.time.Instant;
import java.util.List;

import io.quarkus.runtime.annotations.RegisterForReflection;

@RegisterForReflection
public record HeartbeatStatus(HeartbeatSettings settings, Instant nextRun, HeartbeatRun lastRun,
        int minimumIntervalMinutes, int maximumDailyRuns, int remainingDailyRuns,
        int deadlineSeconds, List<String> availableProviders,
        boolean destinationAvailable, boolean storageAvailable) {
}
