package dev.omatheusmesmo.qlawkus.tool;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import io.quarkus.logging.Log;

/** Fires {@link ToolSucceeded}. An observer that fails costs the call nothing: its result is already there. */
@ApplicationScoped
public class ToolSuccesses {

    private final Event<ToolSucceeded> events;

    @Inject
    public ToolSuccesses(Event<ToolSucceeded> events) {
        this.events = events;
    }

    public void announce(String tool) {
        try {
            events.fire(new ToolSucceeded(tool));
        } catch (RuntimeException e) {
            Log.warnf("An observer of the successful call of %s failed (%s)", tool, e.getClass().getSimpleName());
        }
    }
}
