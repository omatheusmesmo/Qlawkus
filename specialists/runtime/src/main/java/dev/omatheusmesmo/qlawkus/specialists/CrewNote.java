package dev.omatheusmesmo.qlawkus.specialists;

import java.time.Instant;

import io.quarkus.runtime.annotations.RegisterForReflection;

/** One bounded owner note targeted at a crew worker and persisted on the crew board. */
@RegisterForReflection
public record CrewNote(String id, String text, NoteStatus status, Instant createdAt, Instant deliveredAt,
        String actor) {

    CrewNote delivered(Instant at) {
        return new CrewNote(id, text, NoteStatus.DELIVERED, createdAt, at, actor);
    }

    CrewNote undelivered() {
        return status == NoteStatus.QUEUED
                ? new CrewNote(id, text, NoteStatus.UNDELIVERED, createdAt, deliveredAt, actor)
                : this;
    }
}
