package dev.omatheusmesmo.qlawkus.tools.google.calendar;

import com.fasterxml.jackson.databind.JsonNode;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How the gated Calendar calls read on an approval card: the event's title and, where it matters, its time. */
final class CalendarSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("deleteEvent", args -> new ApprovalEffect("Approve deleting an event?",
                    event("Delete", args, "currentTitle"), "Delete", "Keep"))
            .tool("updateEvent", args -> new ApprovalEffect("Approve changing an event?",
                    event("Change", args, "currentTitle") + newStart(args), "Change", "Don't change"))
            .tool("createEvent", args -> new ApprovalEffect("Approve creating an event?",
                    event("Create", args, "summary") + starting(args), "Create", "Don't create"))
            .build();

    private CalendarSummaries() {
    }

    private static String event(String verb, JsonNode args, String titleField) {
        String title = ApprovalText.text(args, titleField);
        return title.isEmpty() ? verb + " an event" : verb + " the event \"" + ApprovalText.clip(title) + "\"";
    }

    private static String newStart(JsonNode args) {
        String start = ApprovalText.text(args, "startTime");
        return start.isEmpty() ? "" : " (new start " + ApprovalText.clip(start) + ")";
    }

    private static String starting(JsonNode args) {
        String start = ApprovalText.text(args, "startTime");
        return start.isEmpty() ? "" : " starting " + ApprovalText.clip(start);
    }
}
