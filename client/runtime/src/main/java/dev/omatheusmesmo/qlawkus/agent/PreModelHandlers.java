package dev.omatheusmesmo.qlawkus.agent;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import io.quarkus.logging.Log;

/**
 * The seam every chat entry point (messaging adapters and the REST chat) goes through before it calls the
 * model. A claimed message is answered here and never forwarded: a handler that fails still produces a
 * reply, because falling through to the model would hand it the very text the handler exists to keep away.
 */
@ApplicationScoped
public class PreModelHandlers {

    static final String FAILURE_REPLY = "Something went wrong handling that message. It was not sent to the model; please try again.";

    private final Instance<PreModelHandler> handlers;
    private final AgentDeliveryContext delivery;

    @Inject
    public PreModelHandlers(@Any Instance<PreModelHandler> handlers, AgentDeliveryContext delivery) {
        this.handlers = handlers;
        this.delivery = delivery;
    }

    /** Whether some handler owns {@code text}, so it must not reach the model. */
    public boolean claims(String text) {
        return find(text) != null;
    }

    /**
     * Replies to a message that {@link #claims} accepted. Blocking: call it from a worker thread. Never
     * throws and never returns the message text. The handler runs with {@code origin} as its delivery context, as
     * a turn of the agent does, so what it starts can answer in the same chat.
     */
    public String handle(String text, AgentDeliveryContext.Snapshot origin) {
        PreModelHandler handler = find(text);
        if (handler == null) {
            return FAILURE_REPLY;
        }
        AgentDeliveryContext.Snapshot previous = delivery.snapshot();
        delivery.restore(origin);
        try {
            return handler.handle(text);
        } catch (RuntimeException e) {
            Log.warnf("PreModelHandlers: %s failed, exception=%s", handler.getClass().getSimpleName(),
                    e.getClass().getSimpleName());
            return FAILURE_REPLY;
        } finally {
            delivery.restore(previous);
        }
    }

    private PreModelHandler find(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        for (PreModelHandler handler : handlers) {
            if (handler.claims(text)) {
                return handler;
            }
        }
        return null;
    }
}
