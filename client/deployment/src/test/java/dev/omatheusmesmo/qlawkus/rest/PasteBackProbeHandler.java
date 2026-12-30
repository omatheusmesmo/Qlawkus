package dev.omatheusmesmo.qlawkus.rest;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.PreModelHandler;

/**
 * A stand-in for an extension's handler: it owns messages that start with {@link #PREFIX} and replies
 * without echoing them, so a test can tell the model never saw the text.
 */
@ApplicationScoped
public class PasteBackProbeHandler implements PreModelHandler {

    public static final String PREFIX = "paste-back: ";
    public static final String REPLY = "Handled before the model.";

    private final AgentDeliveryContext delivery;
    private volatile AgentDeliveryContext.Snapshot origin;

    @Inject
    public PasteBackProbeHandler(AgentDeliveryContext delivery) {
        this.delivery = delivery;
    }

    /** Where the last claimed message came from, as the handler saw it. */
    public AgentDeliveryContext.Snapshot origin() {
        return origin;
    }

    @Override
    public boolean claims(String text) {
        return text != null && text.startsWith(PREFIX);
    }

    @Override
    public String handle(String text) {
        origin = delivery.snapshot();
        return REPLY;
    }
}
