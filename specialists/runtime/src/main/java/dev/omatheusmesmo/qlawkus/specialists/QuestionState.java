package dev.omatheusmesmo.qlawkus.specialists;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** State of a question asked by a crew worker through {@code askOwner}. */
@RegisterForReflection
public enum QuestionState {
    PENDING,
    ANSWERED,
    TIMEOUT,
    REFUSED,
    CANCELLED
}
