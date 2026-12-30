package dev.omatheusmesmo.qlawkus.agent;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;

import io.smallrye.mutiny.Uni;

/**
 * Lets one turn at a time run on a conversation, so a message that arrives while the agent is still
 * answering waits its turn instead of racing it on the same memory. The console, every messaging channel
 * and the background resumes share one conversation on purpose, so they share this gate too.
 *
 * <p>
 * A turn takes a {@link Permit} before it touches the conversation (including the work done before the
 * model call) and releases it when the turn ends, whatever the outcome. Waiting turns are served in the
 * order they arrived. The gate never blocks a thread: {@link #acquire} is a {@link Uni}, and
 * {@link #exclusively} is the blocking form for a caller that already runs on a worker thread.
 *
 * <p>
 * It is not reentrant: a turn that starts another turn on the same conversation and waits for it would
 * wait for itself, so such a call must not take the gate again. Commands that never reach the model
 * (approvals, permissions, sessions, stop) must not take it either, or they would queue behind the turn
 * they are meant to settle.
 */
@ApplicationScoped
public class ConversationTurnGate {

    private final Object lock = new Object();
    private final Map<String, Deque<CompletableFuture<Permit>>> waiting = new HashMap<>();

    /** Takes the conversation, waiting for the turns ahead of it. Nothing is taken until subscribed. */
    public Uni<Permit> acquire(String conversationId) {
        return acquire(conversationId, () -> {
        });
    }

    /**
     * Like {@link #acquire(String)}, and runs {@code onQueued} on the subscribing thread when the
     * conversation is busy, before the wait starts, so the caller can tell the owner the message is queued.
     */
    public Uni<Permit> acquire(String conversationId, Runnable onQueued) {
        return acquire(conversationId, onQueued, null);
    }

    /** Stop and handoff complete the same waiter. A null permit means Stop won while queued. */
    Uni<Permit> acquire(String conversationId, Runnable onQueued, CompletionStage<?> stop) {
        return Uni.createFrom().deferred(() -> {
            CompletableFuture<Permit> waiter;
            synchronized (lock) {
                Deque<CompletableFuture<Permit>> queue = waiting.get(conversationId);
                if (queue == null) {
                    waiting.put(conversationId, new ArrayDeque<>());
                    return Uni.createFrom().item(new Permit(this, conversationId, false));
                }
                waiter = new CompletableFuture<>();
                queue.addLast(waiter);
            }
            onQueued.run();
            if (stop != null) {
                stop.thenRun(() -> {
                    if (waiter.complete(null)) {
                        removeWaiter(conversationId, waiter);
                    }
                });
            }
            return Uni.createFrom().completionStage(waiter)
                    .onCancellation().invoke(() -> abandon(conversationId, waiter));
        });
    }

    /** Runs {@code work} holding the conversation. Blocks the calling worker thread while it waits. */
    public <T> T exclusively(String conversationId, Supplier<T> work) {
        Permit permit = acquire(conversationId).await().indefinitely();
        try {
            return work.get();
        } finally {
            permit.release();
        }
    }

    /** Whether a turn holds {@code conversationId} now. */
    public boolean busy(String conversationId) {
        synchronized (lock) {
            return waiting.containsKey(conversationId);
        }
    }

    /** Whether a turn holds any conversation now. */
    public boolean busy() {
        synchronized (lock) {
            return !waiting.isEmpty();
        }
    }

    private void abandon(String conversationId, CompletableFuture<Permit> waiter) {
        if (waiter.cancel(false)) {
            removeWaiter(conversationId, waiter);
        } else {
            Permit granted = waiter.getNow(null);
            if (granted != null) {
                granted.release();
            }
        }
    }

    private void removeWaiter(String conversationId, CompletableFuture<Permit> waiter) {
        synchronized (lock) {
            Deque<CompletableFuture<Permit>> queue = waiting.get(conversationId);
            if (queue != null) {
                queue.remove(waiter);
            }
        }
    }

    private void release(String conversationId) {
        while (true) {
            CompletableFuture<Permit> next;
            synchronized (lock) {
                Deque<CompletableFuture<Permit>> queue = waiting.get(conversationId);
                if (queue == null) {
                    return;
                }
                next = queue.pollFirst();
                if (next == null) {
                    waiting.remove(conversationId);
                    return;
                }
            }
            if (next.complete(new Permit(this, conversationId, true))) {
                return;
            }
        }
    }

    /** The right to run a turn on one conversation. Releasing it more than once does nothing. */
    public static final class Permit {

        private final ConversationTurnGate gate;
        private final String conversationId;
        private final boolean queued;
        private final AtomicBoolean released = new AtomicBoolean();

        private Permit(ConversationTurnGate gate, String conversationId, boolean queued) {
            this.gate = gate;
            this.conversationId = conversationId;
            this.queued = queued;
        }

        /** Whether this turn had to wait for another one to end. */
        public boolean queued() {
            return queued;
        }

        public void release() {
            if (released.compareAndSet(false, true)) {
                gate.release(conversationId);
            }
        }
    }
}
