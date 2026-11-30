package dev.omatheusmesmo.qlawkus.specialists;

import io.quarkus.runtime.annotations.RegisterForReflection;
import java.time.Instant;

/** The owner's decision on one gated call of a worker, with a redacted and bounded summary of its result. */
@RegisterForReflection
public record CrewApproval(String id, String tool, String status, String summary, Instant decidedAt) {
}
