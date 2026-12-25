package dev.omatheusmesmo.qlawkus.messaging.progress;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;

/**
 * The tool activity of one messaging turn. A tool is started when the model's response asks for it
 * and ended when the agent has executed it, so a line on the status message spans the real tool
 * run. The turn's reporter is null when the chat's mode shows no tools; the counts still apply. The events of one
 * turn fire on the thread that runs the agent call, which is also the thread that reads {@link #work()} when the
 * call ends, so the counters need no lock.
 */
public final class ToolProgressTurn {

    private static final long NANOS_PER_MILLI = 1_000_000L;

    private final ToolProgressReporter reporter;
    private final Function<String, AccessClass> classifier;
    private final Map<String, Long> startedAtNanos = new HashMap<>();
    private final long startedAt = System.nanoTime();
    private int toolCalls;
    private int changingCalls;
    private String lastChanging;
    private AccessClass highest = AccessClass.READ;

    public ToolProgressTurn(ToolProgressReporter reporter) {
        this(reporter, name -> AccessClass.EXECUTE);
    }

    /** {@code classifier} gives the access class of a tool by the name the model sees. */
    public ToolProgressTurn(ToolProgressReporter reporter, Function<String, AccessClass> classifier) {
        this.reporter = reporter;
        this.classifier = classifier;
    }

    public void toolRequested(String id, String name, String arguments) {
        toolCalls++;
        AccessClass accessClass = classifier.apply(name);
        if (accessClass != AccessClass.READ) {
            changingCalls++;
            lastChanging = name;
        }
        if (accessClass.compareTo(highest) > 0) {
            highest = accessClass;
        }
        startedAtNanos.put(id, System.nanoTime());
        if (reporter != null) {
            reporter.toolStarted(id, name, arguments);
        }
    }

    /**
     * What the turn has asked for so far. Counted when the model requests a tool, not when it finishes, so a tool
     * that was running when the turn failed is in it.
     */
    public TurnWork work() {
        return new TurnWork(toolCalls, changingCalls, lastChanging, highest);
    }

    public void toolExecuted(String id, String name) {
        Long started = startedAtNanos.remove(id);
        long durationMs = started == null ? 0 : (System.nanoTime() - started) / NANOS_PER_MILLI;
        if (reporter != null) {
            reporter.toolEnded(id, name, true, durationMs);
        }
    }

    public void compactionInProgress() {
        if (reporter != null) {
            reporter.compactionInProgress();
        }
    }

    public void finish(ProgressCompletion completion) {
        if (reporter != null) {
            reporter.complete(completion, work().calls(), (System.nanoTime() - startedAt) / NANOS_PER_MILLI);
        }
    }
}
