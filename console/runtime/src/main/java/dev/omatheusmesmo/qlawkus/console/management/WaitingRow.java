package dev.omatheusmesmo.qlawkus.console.management;

import java.time.ZoneId;

import dev.omatheusmesmo.qlawkus.waiting.WaitingAction;
import dev.omatheusmesmo.qlawkus.waiting.WaitingEntry;
import dev.omatheusmesmo.qlawkus.waiting.WaitingKind;

/**
 * One waiting item as the console page draws it. A path is null when the item offers no such action. There is no
 * approve: the row holds one line, and the owner approves where the arguments of the call are shown.
 */
public record WaitingRow(String kind, String kindLabel, String id, String key, String summary, String href,
        boolean dismissible, TimeLabel since, String denyPath, String resumePath,
        String cancelPath) {

    static WaitingRow of(WaitingEntry entry, ZoneId zone, boolean crews) {
        boolean crew = entry.href() != null && entry.href().startsWith("/console/crews/");
        return new WaitingRow(entry.kind().label(), label(entry.kind()), entry.id(), entry.key(), entry.summary(),
                crew && !crews ? null : entry.href(), entry.dismissible(), TimeLabel.of(entry.since(), zone),
                path(entry, "deny"), path(entry, "resume"), path(entry, "cancel"));
    }

    static String label(WaitingKind kind) {
        return switch (kind) {
            case APPROVAL -> "Approval";
            case OWNER_ACTION -> "Owner action";
            case CREW_QUESTION -> "Crew question";
            case CREW_STOPPED -> "Crew stopped";
            case TASK_PAUSED -> "Task paused";
            case SPENDING_LIMIT -> "Spending limit";
            case INTERRUPTED -> "Interrupted";
        };
    }

    private static String path(WaitingEntry entry, String name) {
        return entry.actions().stream().filter(action -> name.equals(action.name())).map(WaitingAction::path)
                .findFirst().orElse(null);
    }
}
