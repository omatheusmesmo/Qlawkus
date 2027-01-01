package dev.omatheusmesmo.qlawkus.metrics;

import java.util.Optional;
import java.util.function.Consumer;

/**
 * The outcome a seam reports for the tool call running on this thread. The {@code ToolExecutor} contract
 * returns only text, so a seam that refuses or holds a call cannot say so through its return value; it
 * reports here instead, and {@code MeteredToolExecutor} reads the scope it opened around the call. The
 * seams sit under the meter on the same thread, so a report reaches the scope of the call that made it.
 *
 * <p>
 * A report outside a call is dropped, so a seam that runs on its own (an approved call replayed on
 * resume) costs nothing. The first report of a call wins. A seam that holds or refuses a call does not
 * pass it further in, so in practice only one seam reports per call.
 */
public final class ToolCallOutcome implements AutoCloseable {

    private static final ThreadLocal<ToolCallOutcome> CURRENT = new ThreadLocal<>();
    private static final ThreadLocal<Consumer<ToolOutcome>> OBSERVER = new ThreadLocal<>();

    private final ToolCallOutcome enclosing;
    private ToolOutcome reported;

    private ToolCallOutcome(ToolCallOutcome enclosing) {
        this.enclosing = enclosing;
        this.reported = null;
    }

    public static ToolCallOutcome open() {
        ToolCallOutcome scope = new ToolCallOutcome(CURRENT.get());
        CURRENT.set(scope);
        return scope;
    }

    public static void report(ToolOutcome outcome) {
        ToolCallOutcome current = CURRENT.get();
        if (current != null && current.reported == null) {
            current.reported = outcome;
        } else if (current == null) {
            notifyObserver(outcome);
        }
    }

    public interface Scope extends AutoCloseable {

        @Override
        void close();
    }

    /** Observes the outcome reported for calls run on this thread inside the returned scope. */
    public static Scope observe(Consumer<ToolOutcome> observer) {
        Consumer<ToolOutcome> previous = OBSERVER.get();
        OBSERVER.set(observer);
        return () -> {
            if (previous == null) {
                OBSERVER.remove();
            } else {
                OBSERVER.set(previous);
            }
        };
    }

    /** Notifies any thread-local observer of a finished call's final outcome. */
    public static void notifyObserver(ToolOutcome outcome) {
        Consumer<ToolOutcome> observer = OBSERVER.get();
        if (observer != null && outcome != null) {
            observer.accept(outcome);
        }
    }

    public Optional<ToolOutcome> reported() {
        return Optional.ofNullable(reported);
    }

    @Override
    public void close() {
        if (enclosing == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(enclosing);
        }
    }
}
