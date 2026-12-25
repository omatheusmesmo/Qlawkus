package dev.omatheusmesmo.qlawkus.approval;

import java.util.List;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.card.MessageCard;

/**
 * The owner prompt for several requests held in the same turn, as one card that decides all of them. Each request
 * keeps its own record, binding and decision: the card's buttons and typed form are N decisions, never a new kind of
 * grant. The first request's id names the group in the button payloads. The other fields mean what they do on
 * {@link ApprovalPromptEvent}.
 */
public record ApprovalBatchPromptEvent(String providerId, String chatId, List<ApprovalRequest> requests,
        MessageCard card, Optional<String> crewId, String threadId, String language) {

    public ApprovalBatchPromptEvent {
        requests = List.copyOf(requests);
    }

    /** The id the group is known by: the first request's. */
    public String leadId() {
        return requests.get(0).id();
    }
}
