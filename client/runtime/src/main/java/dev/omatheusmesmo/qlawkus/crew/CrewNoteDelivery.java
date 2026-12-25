package dev.omatheusmesmo.qlawkus.crew;

import java.util.List;

import dev.omatheusmesmo.qlawkus.agent.Principals;

/**
 * Optional SPI implemented by {@code qlawkus-specialists} to drain queued notes at the next tool boundary of a
 * running crew worker.
 */
public interface CrewNoteDelivery {

    /**
     * One queued note paired with the actor that wrote it. Blank or null legacy actors normalize to
     * {@link Principals#OWNER}.
     */
    record Note(String text, String actor) {

        public Note {
            actor = normalizeActor(actor);
        }

        /** Whether this note came directly from the owner rather than the coordinator agent or another actor. */
        public boolean isOwner() {
            return isOwnerActor(actor);
        }

        /** Normalizes legacy blank or null note actors to {@link Principals#OWNER}. */
        public static String normalizeActor(String actor) {
            return actor == null || actor.isBlank() ? Principals.OWNER : actor;
        }

        /** Whether {@code actor} represents the owner directly. */
        public static boolean isOwnerActor(String actor) {
            String normalized = normalizeActor(actor);
            return Principals.OWNER.equals(normalized)
                    || normalized.startsWith("messaging:")
                    || normalized.startsWith("console:");
        }
    }

    /**
     * Atomically claims and marks delivered any queued notes waiting for the running worker identified by
     * {@code conversationId}.
     */
    List<Note> drainPendingNotes(String conversationId);
}
