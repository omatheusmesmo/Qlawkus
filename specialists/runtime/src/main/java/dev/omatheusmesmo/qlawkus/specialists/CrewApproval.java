package dev.omatheusmesmo.qlawkus.specialists;

import java.time.Instant;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** The owner's decision on one gated call of a worker, with a redacted and bounded summary of its result. */
@RegisterForReflection
public record CrewApproval(String id, String tool, String status, String summary, Instant decidedAt) {
}
