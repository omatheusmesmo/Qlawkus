package dev.omatheusmesmo.qlawkus.agent;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.ObservesAsync;
import jakarta.inject.Inject;

import io.quarkus.arc.Arc;
import io.quarkus.arc.ManagedContext;
import io.quarkus.logging.Log;
import io.smallrye.mutiny.infrastructure.Infrastructure;

/**
 * After a Google OAuth callback completes, re-invokes the agent for the same conversation so it
 * retries the original request and delivers the result back to the chat. Relies on the agent's
 * persistent chat memory (keyed by memoryId) to recall what the user was doing.
 */
@ApplicationScoped
public class OAuthRetryListener {

    private static final String RETRY_PROMPT = ProgramMessage.AUTHORIZATION.opening()
            + "Please continue and complete the request "
            + "I was making before authorization was needed.";

    private final AgentRunner agentRunner;

    private final AgentDeliveryContext deliveryContext;
    private final Event<WorkflowResultReadyEvent> resultEvent;
    private final ConversationTurnGate gate;

    @Inject
    public OAuthRetryListener(AgentRunner agentRunner, AgentDeliveryContext deliveryContext,
            Event<WorkflowResultReadyEvent> resultEvent, ConversationTurnGate gate) {
        this.agentRunner = agentRunner;
        this.deliveryContext = deliveryContext;
        this.resultEvent = resultEvent;
        this.gate = gate;
    }

    void onOAuthCallbackCompleted(@ObservesAsync OAuthCallbackCompletedEvent event) {
        Infrastructure.getDefaultWorkerPool().execute(() -> {
            ManagedContext requestContext = Arc.container().requestContext();
            boolean activated = false;
            if (!requestContext.isActive()) {
                requestContext.activate();
                activated = true;
            }
            try {
                resume(event);
            } finally {
                if (activated) {
                    requestContext.terminate();
                }
            }
        });
    }

    void resume(OAuthCallbackCompletedEvent event) {
        String memoryId = event.memoryId();
        Log.infof("OAuthRetryListener: resuming agent for memoryId=%s", memoryId);

        if (ConversationId.isCrew(memoryId)) {
            Log.info("OAuthRetryListener: a crew worker is not revived, start the work again from the chat");
            return;
        }

        if (event.providerId() == null || event.chatId() == null) {
            Log.infof("OAuthRetryListener: no delivery info, agent will resume on next user message");
            return;
        }

        deliveryContext.set(memoryId, event.providerId(), event.chatId());
        try {
            String response = gate.exclusively(memoryId, () -> agentRunner.chat(memoryId, RETRY_PROMPT));
            Log.infof("OAuthRetryListener: agent resumed for memoryId=%s, responseLen=%d",
                    memoryId, response != null ? response.length() : 0);

            if (response != null && !response.isBlank()) {
                resultEvent.fireAsync(new WorkflowResultReadyEvent(MessageOrigin.REPLY,
                        event.providerId(), event.chatId(), response));
                Log.infof("OAuthRetryListener: fired WorkflowResultReadyEvent for provider=%s chatId=%s",
                        event.providerId(), event.chatId());
            }
        } catch (Exception e) {
            Log.errorf(e, "OAuthRetryListener: failed to resume agent for memoryId=%s", memoryId);
        } finally {
            deliveryContext.clear();
        }
    }
}
