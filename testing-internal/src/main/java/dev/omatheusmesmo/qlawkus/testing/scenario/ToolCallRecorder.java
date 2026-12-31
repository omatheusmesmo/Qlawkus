package dev.omatheusmesmo.qlawkus.testing.scenario;

import java.util.ArrayList;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;

import dev.omatheusmesmo.qlawkus.tool.ToolSucceeded;

/** The tools that ran since it was last asked. A call that was held, refused or failed is not among them. */
@ApplicationScoped
class ToolCallRecorder {

    private final List<String> ran = new ArrayList<>();

    synchronized void ran(@Observes ToolSucceeded tool) {
        ran.add(tool.tool());
    }

    synchronized List<String> take() {
        List<String> taken = List.copyOf(ran);
        ran.clear();
        return taken;
    }
}
