package dev.omatheusmesmo.qlawkus.triggers;

import java.time.Duration;
import java.time.Instant;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.activity.ActivityEntry;
import dev.omatheusmesmo.qlawkus.activity.ActivityKind;
import dev.omatheusmesmo.qlawkus.activity.ActivityLog;
import dev.omatheusmesmo.qlawkus.activity.ActivityRecorder;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentRunner;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.agent.WorkflowResultReadyEvent;
import dev.omatheusmesmo.qlawkus.model.WorkloadContext;
import dev.omatheusmesmo.qlawkus.store.WorkingMemoryStore;
import dev.omatheusmesmo.qlawkus.task.OwnerChat;
import io.quarkus.arc.Arc;
import io.quarkus.arc.DefaultBean;
import io.quarkus.arc.ManagedContext;
import io.quarkus.logging.Log;

/**
 * The trigger as a real agent turn, with the agent's tools. It runs in a conversation of its own that is
 * emptied before and after the run, so a trigger starts from nothing and leaves nothing in the owner's thread,
 * on the {@code batch} workload, and under the conversation gate so a resumed approval never runs beside it.
 * The delivery context carries the owner's chat, which is where the reply, and an approval prompt, go.
 */
@DefaultBean
@ApplicationScoped
public class AgentTriggerTurn implements TriggerTurn {

    private final AgentRunner agent;
    private final AgentDeliveryContext delivery;
    private final WorkingMemoryStore memory;
    private final ConversationTurnGate gate;
    private final Event<WorkflowResultReadyEvent> results;
    private final ActivityLog activityLog;

    @Inject
    public AgentTriggerTurn(AgentRunner agent, AgentDeliveryContext delivery, WorkingMemoryStore memory,
            ConversationTurnGate gate, Event<WorkflowResultReadyEvent> results, ActivityLog activityLog) {
        this.agent = agent;
        this.delivery = delivery;
        this.memory = memory;
        this.gate = gate;
        this.results = results;
        this.activityLog = activityLog;
    }

    @Override
    public void run(Request request) {
        long startedAt = System.nanoTime();
        String conversation = ConversationId.trigger(request.name());
        OwnerChat destination = request.destination();
        ManagedContext requests = Arc.container().requestContext();
        boolean activated = !requests.isActive();
        if (activated) {
            requests.activate();
        }
        delivery.set(conversation, destination.providerId(), destination.chatId(), true);
        String outcome = "sent";
        try {
            String reply = gate.exclusively(conversation, () -> {
                memory.deleteMessages(conversation);
                try {
                    return WorkloadContext.callAs(WorkloadContext.BATCH, () -> agent.chat(conversation, request.prompt()));
                } finally {
                    clear(conversation);
                }
            });
            if (reply == null || reply.isBlank()) {
                outcome = "no-reply";
                send(destination, "The trigger " + request.name() + " ran, but I came back with nothing to report.");
            } else {
                send(destination, reply);
            }
        } catch (RuntimeException failure) {
            outcome = "failed";
            Log.warnf("Trigger %s run=%s failed (%s)", request.name(), request.runId(), failure.getClass().getSimpleName());
            send(destination, "The trigger " + request.name() + " could not finish ("
                    + failure.getClass().getSimpleName() + ").");
        } finally {
            delivery.clear();
            if (activated) {
                requests.terminate();
            }
            Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);
            ActivityRecorder.recordSafely(activityLog, new ActivityEntry(Instant.now(), ActivityKind.TRIGGER, request.name(),
                    outcome, elapsed.toMillis(), destination.providerId(), conversation));
        }
    }

    private void send(OwnerChat destination, String text) {
        results.fireAsync(new WorkflowResultReadyEvent(MessageOrigin.TRIGGER, destination.providerId(),
                destination.chatId(), text));
    }

    private void clear(String conversation) {
        try {
            memory.deleteMessages(conversation);
        } catch (RuntimeException failure) {
            Log.warnf("Could not clear the trigger conversation (%s)", failure.getClass().getSimpleName());
        }
    }
}
