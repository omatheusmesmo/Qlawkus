package dev.omatheusmesmo.qlawkus.ops.security;

import java.time.Instant;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * The owner's word that a risky setting is a deliberate choice.
 *
 * @param state the finding it was given for. It says nothing about another state of the same check.
 */
@RegisterForReflection
public record SecurityAcknowledgement(String state, String reason, String by, Instant at) {
}
