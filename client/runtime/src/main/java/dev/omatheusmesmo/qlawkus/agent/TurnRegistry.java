package dev.omatheusmesmo.qlawkus.agent;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.enterprise.context.ApplicationScoped;

import io.smallrye.mutiny.Multi;

/**
 * The turns of {@link AgentStream} that are running now, by turn id, so the owner can stop one from outside
 * the stream that carries it. A turn is known from the moment it is subscribed until it ends, however it ends.
 */
@ApplicationScoped
public class TurnRegistry {

    private final Map<String, Handle> running = new ConcurrentHashMap<>();

    /** Stops the running turn {@code turnId}; false when no turn with that id is running. */
    public boolean cancel(String turnId) {
        Handle handle = turnId == null ? null : running.get(turnId);
        if (handle == null) {
            return false;
        }
        handle.cancel();
        return true;
    }

    /** Make the turn cancellable before the first event advertises its id. */
    public <T> Multi<T> track(String turnId, Multi<T> stream) {
        return Multi.createFrom().deferred(() -> {
            Handle handle = open(turnId);
            return stream.onTermination().invoke(() -> running.remove(turnId, handle));
        });
    }

    Handle open(String turnId) {
        return running.computeIfAbsent(turnId, ignored -> new Handle());
    }

    void close(String turnId) {
        running.remove(turnId);
    }

    static final class Handle {

        private final CompletableFuture<Boolean> signal = new CompletableFuture<>();

        void cancel() {
            signal.complete(Boolean.TRUE);
        }

        boolean cancelled() {
            return signal.isDone();
        }

        CompletionStage<Boolean> cancellation() {
            return signal.copy();
        }
    }
}
