package dev.omatheusmesmo.qlawkus.routine;

import java.util.Optional;

import dev.omatheusmesmo.qlawkus.task.OwnerChat;

/**
 * What a routine does when it is due.
 *
 * @param prompt what the agent would be asked if it ran now
 * @param destination the chat the report would go to now, empty when the owner has not written from one
 */
public record RoutineView(Routine routine, boolean enabled, String cron, String timeZone, String prompt,
        Optional<OwnerChat> destination) {
}
