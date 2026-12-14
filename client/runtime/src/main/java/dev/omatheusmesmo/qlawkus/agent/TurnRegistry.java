package dev.omatheusmesmo.qlawkus.agent;

import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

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

    Handle open(String turnId) {
        Handle handle = new Handle();
        running.put(turnId, handle);
        return handle;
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

        Multi<Boolean> cancellation() {
            return Uni.createFrom().completionStage(signal).toMulti();
        }
    }
}
