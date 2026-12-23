package dev.omatheusmesmo.qlawkus.app;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** The chat requests the agent sent, as the JSON text the provider received. */
public class RequestLog {

    private final List<String> bodies = new CopyOnWriteArrayList<>();

    void add(String body) {
        bodies.add(body);
    }

    List<String> bodies() {
        return List.copyOf(bodies);
    }
}
