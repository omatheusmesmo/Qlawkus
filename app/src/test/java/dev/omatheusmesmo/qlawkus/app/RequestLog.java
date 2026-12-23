package dev.omatheusmesmo.qlawkus.app;

import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;

/** The chat requests the agent sent, as the JSON text the provider received, and the tool calls it gets back. */
public class RequestLog {

    /** A tool call the scripted model answers with, once, to the first request that offers tools. */
    record ToolCall(String name, String arguments) {
    }

    private final List<String> bodies = new CopyOnWriteArrayList<>();
    private final Queue<ToolCall> script = new ConcurrentLinkedQueue<>();

    void add(String body) {
        bodies.add(body);
    }

    List<String> bodies() {
        return List.copyOf(bodies);
    }

    void clear() {
        bodies.clear();
    }

    void willCall(String tool, String arguments) {
        script.add(new ToolCall(tool, arguments));
    }

    Optional<ToolCall> nextCall() {
        return Optional.ofNullable(script.poll());
    }

    boolean scriptIsDone() {
        return script.isEmpty();
    }
}
