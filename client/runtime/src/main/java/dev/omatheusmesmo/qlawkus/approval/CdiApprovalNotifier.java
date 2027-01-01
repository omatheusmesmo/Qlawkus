package dev.omatheusmesmo.qlawkus.approval;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.card.MessageCard;

/**
 * Delivers approval notices through CDI events. A request waiting for the owner becomes an
 * {@link ApprovalPromptEvent} carrying its approval card; every other notice is plain chat output on
 * the same event the rest of the agent uses. The outcome of an {@link OwnerAction} is announced in the
 * chat without resuming the model, since there is no tool call for it to continue.
 */
@ApplicationScoped
public class CdiApprovalNotifier implements ApprovalNotifier {

    private final Event<WorkflowResultReadyEvent> resultEvent;
    private final Event<ApprovalPromptEvent> promptEvent;
    private final Event<ApprovalBatchPromptEvent> batchPromptEvent;
    private final Event<ApprovalOutcomeEvent> outcomeEvent;
    private final Event<ApprovalChangedEvent> changedEvent;

    @Inject
    public CdiApprovalNotifier(Event<WorkflowResultReadyEvent> resultEvent, Event<ApprovalPromptEvent> promptEvent,
            Event<ApprovalBatchPromptEvent> batchPromptEvent, Event<ApprovalOutcomeEvent> outcomeEvent,
            Event<ApprovalChangedEvent> changedEvent) {
        this.resultEvent = resultEvent;
        this.promptEvent = promptEvent;
        this.batchPromptEvent = batchPromptEvent;
        this.outcomeEvent = outcomeEvent;
        this.changedEvent = changedEvent;
    }

    @Override
    public void notifyOrigin(ApprovalRequest request, String text) {
        if (request.providerId() == null || request.chatId() == null) {
            return;
        }
        resultEvent.fireAsync(new WorkflowResultReadyEvent(MessageOrigin.REPLY, request.providerId(), request.chatId(),
                request.threadId(), text));
    }

    @Override
    public void prompt(ApprovalRequest request, MessageCard card) {
        prompt(request, card, null);
    }

    @Override
    public void prompt(ApprovalRequest request, MessageCard card, String language) {
        if (request.providerId() == null || request.chatId() == null) {
            return;
        }
        promptEvent.fireAsync(new ApprovalPromptEvent(request.providerId(), request.chatId(), request.id(), card,
                Optional.ofNullable(ConversationId.crewId(request.memoryId())), request.threadId(), language));
    }

    @Override
    public void promptBatch(List<ApprovalRequest> requests, List<MessageCard> cards, MessageCard batchCard,
            String language) {
        ApprovalRequest lead = requests.get(0);
        if (lead.providerId() == null || lead.chatId() == null) {
            return;
        }
        batchPromptEvent.fireAsync(new ApprovalBatchPromptEvent(lead.providerId(), lead.chatId(), requests, batchCard,
                Optional.ofNullable(ConversationId.crewId(lead.memoryId())), lead.threadId(), language));
    }

    @Override
    public void decided(ApprovalRequest request) {
        if (request.isOwnerAction()) {
            announce(request);
            return;
        }
        outcomeEvent.fireAsync(new ApprovalOutcomeEvent(request));
    }

    @Override
    public void deniedBatch(List<ApprovalRequest> requests) {
        // A typed command can list requests from different chats, threads or worker boards.
        record Origin(String memoryId, String providerId, String chatId, String threadId) {
        }
        var groups = new LinkedHashMap<Origin, List<ApprovalRequest>>();
        for (ApprovalRequest request : requests) {
            if (request.isOwnerAction() || ConversationId.isCrew(request.memoryId())) {
                decided(request);
                continue;
            }
            var origin = new Origin(request.memoryId(), request.providerId(), request.chatId(), request.threadId());
            groups.computeIfAbsent(origin, ignored -> new ArrayList<>()).add(request);
        }
        groups.values().forEach(group -> outcomeEvent.fireAsync(new ApprovalOutcomeEvent(group.getFirst(), group)));
    }

    @Override
    public void changed(ApprovalRequest request) {
        if (request.providerId() == null || request.chatId() == null) {
            return;
        }
        changedEvent.fireAsync(new ApprovalChangedEvent(request));
    }

    private void announce(ApprovalRequest request) {
        if (request.providerId() == null || request.chatId() == null) {
            return;
        }
        String text = switch (request.status()) {
            case EXECUTED -> request.resultSummary();
            case FAILED -> "The change was not applied: " + request.resultSummary();
            case DENIED -> "The change was denied and nothing changed.";
            case CLOSED -> "The review was closed and the change was not applied again.";
            default -> "The change is " + request.status().name().toLowerCase(Locale.ROOT) + ".";
        };
        resultEvent.fireAsync(new WorkflowResultReadyEvent(MessageOrigin.REPLY, request.providerId(), request.chatId(),
                request.threadId(), text));
    }
}
