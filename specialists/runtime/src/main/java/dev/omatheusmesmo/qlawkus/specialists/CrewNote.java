package dev.omatheusmesmo.qlawkus.specialists;

import java.time.Instant;

import dev.omatheusmesmo.qlawkus.agent.Principals;
import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * One bounded note targeted at a crew worker and persisted on the crew board.
 *
 * @param actor who wrote it; a note of an older board without one is the owner's
 */
@RegisterForReflection
public record CrewNote(String id, String text, NoteStatus status, Instant createdAt, Instant deliveredAt,
        String actor) {

    public CrewNote {
        actor = actor == null || actor.isBlank() ? Principals.OWNER : actor;
    }

    /** Whether the owner wrote this note directly, here, in a chat or in the console, and not the coordinator agent. */
    boolean isOfTheOwner() {
        return Principals.OWNER.equals(actor) || actor.startsWith("messaging:") || actor.startsWith("console:");
    }

    CrewNote delivered(Instant at) {
        return new CrewNote(id, text, NoteStatus.DELIVERED, createdAt, at, actor);
    }

    CrewNote undelivered() {
        return status == NoteStatus.QUEUED
                ? new CrewNote(id, text, NoteStatus.UNDELIVERED, createdAt, deliveredAt, actor)
                : this;
    }
}
