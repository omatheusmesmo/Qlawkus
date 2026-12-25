package dev.omatheusmesmo.qlawkus.tools.google.calendar;

import com.fasterxml.jackson.databind.JsonNode;

import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummaryTable;
import dev.omatheusmesmo.qlawkus.approval.ApprovalText;

/** How the gated Calendar calls read on an approval card: the event's title and, where it matters, its time. */
final class CalendarSummaries {

    static final ApprovalSummaryTable TABLE = ApprovalSummaryTable.builder()
            .tool("deleteEvent", args -> new ApprovalEffect("Approve deleting an event?",
                    event("Delete", args, "currentTitle"), "Delete", "Keep"),
                    args -> new ApprovalEffect("Aprovar a exclusão de um evento?",
                            eventInPortuguese("Excluir", args, "currentTitle"),
                            "Excluir", "Manter"))
            .tool("updateEvent", args -> new ApprovalEffect("Approve changing an event?",
                    event("Change", args, "currentTitle") + start(args, " (new start ", ")"), "Change", "Don't change"),
                    args -> new ApprovalEffect("Aprovar a mudança de um evento?",
                            eventInPortuguese("Mudar", args, "currentTitle") + start(args, " (novo início ", ")"),
                            "Mudar", "Não mudar"))
            .tool("createEvent", args -> new ApprovalEffect("Approve creating an event?",
                    event("Create", args, "summary") + start(args, " starting ", ""), "Create", "Don't create"),
                    args -> new ApprovalEffect("Aprovar a criação de um evento?",
                            eventInPortuguese("Criar", args, "summary") + start(args, " com início em ", ""),
                            "Criar", "Não criar"))
            .build();

    private CalendarSummaries() {
    }

    private static String event(String verb, JsonNode args, String titleField) {
        String title = ApprovalText.text(args, titleField);
        return title.isEmpty() ? verb + " an event" : verb + " the event \"" + ApprovalText.clip(title) + "\"";
    }

    private static String eventInPortuguese(String verb, JsonNode args, String titleField) {
        String title = ApprovalText.text(args, titleField);
        return title.isEmpty() ? verb + " um evento" : verb + " o evento \"" + ApprovalText.clip(title) + "\"";
    }

    private static String start(JsonNode args, String before, String after) {
        String start = ApprovalText.text(args, "startTime");
        return start.isEmpty() ? "" : before + ApprovalText.clip(start) + after;
    }
}
