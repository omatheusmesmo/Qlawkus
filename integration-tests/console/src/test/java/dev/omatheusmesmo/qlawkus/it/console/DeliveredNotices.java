package dev.omatheusmesmo.qlawkus.it.console;

import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.ObservesAsync;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Collects what the agent asked to send to a chat, so a test can read it without a messaging provider. */
@ApplicationScoped
class DeliveredNotices {

    private final List<WorkflowResultReadyEvent> events = new CopyOnWriteArrayList<>();

    List<WorkflowResultReadyEvent> events() {
        return events;
    }

    void on(@ObservesAsync WorkflowResultReadyEvent event) {
        events.add(event);
    }
}
