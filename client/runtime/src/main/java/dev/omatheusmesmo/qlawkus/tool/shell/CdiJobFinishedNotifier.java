package dev.omatheusmesmo.qlawkus.tool.shell;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;

/**
 * Delivers the line a job leaves behind as plain chat output on the event the rest of the agent uses for results
 * that arrive without a turn, so it reaches whichever messaging adapter owns the chat and nothing else.
 */
@ApplicationScoped
public class CdiJobFinishedNotifier implements JobFinishedNotifier {

    private final Event<WorkflowResultReadyEvent> resultEvent;

    @Inject
    public CdiJobFinishedNotifier(Event<WorkflowResultReadyEvent> resultEvent) {
        this.resultEvent = resultEvent;
    }

    @Override
    public void finished(String providerId, String chatId, String text) {
        resultEvent.fireAsync(new WorkflowResultReadyEvent(MessageOrigin.BACKGROUND_JOB, providerId, chatId, text));
    }
}
