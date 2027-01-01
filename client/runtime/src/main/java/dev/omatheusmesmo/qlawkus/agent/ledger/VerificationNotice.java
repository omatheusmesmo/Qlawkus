package dev.omatheusmesmo.qlawkus.agent.ledger;

import java.util.Optional;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.tool.shell.ProjectVerifications;

/**
 * Writes, from program state, the lines that tell the owner how far a reply can be trusted: that a conversation's
 * last build or test run is still failing, and how the verification of each configured project it changed ended.
 * A model reports success because the last thing it did worked, so the lines are appended to the reply after the
 * model's text rather than asked of the model. The failing line comes from the {@link TaskLedgers}, which redacted
 * it when the run was recorded; the project lines come from {@link ProjectVerifications}.
 */
@ApplicationScoped
public class VerificationNotice {

    private final TaskLedgers ledgers;
    private final boolean enabled;
    private final ProjectVerifications projects;

    @Inject
    public VerificationNotice(TaskLedgers ledgers, AgentConfig config, ProjectVerifications projects) {
        this(ledgers, config.verification().appendFailure(), projects);
    }

    public VerificationNotice(TaskLedgers ledgers, boolean enabled) {
        this(ledgers, enabled, ProjectVerifications.none());
    }

    public VerificationNotice(TaskLedgers ledgers, boolean enabled, ProjectVerifications projects) {
        this.ledgers = ledgers;
        this.enabled = enabled;
        this.projects = projects;
    }

    /** Call when a turn of {@code memoryId} starts, so a change made during it is noticed. */
    public void begin(Object memoryId) {
        projects.begin(memoryId);
    }

    /** Whether {@link #line} reads the workspace, which must not happen on an event loop. */
    public boolean readsFiles() {
        return projects.configured();
    }

    /**
     * The lines for {@code memoryId}, or nothing when no verification is red and no configured project changed.
     */
    public Optional<String> line(Object memoryId) {
        Optional<String> red = redRun(memoryId);
        Optional<String> project = projects.line(memoryId);
        return Stream.concat(red.stream(), project.stream()).reduce((first, second) -> first + "\n" + second);
    }

    private Optional<String> redRun(Object memoryId) {
        if (!enabled || memoryId == null) {
            return Optional.empty();
        }
        return ledgers.snapshot(memoryId).flatMap(TaskLedger.Snapshot::lastVerification)
                .filter(run -> !run.passed())
                .map(run -> "Last verification still failing: " + run.kind()
                        + (run.failingLine().isEmpty() ? "" : ": " + run.failingLine()) + ".");
    }

    /** The reply with the lines after it, or the reply unchanged when there is none. */
    public String append(Object memoryId, String reply) {
        return line(memoryId).map(line -> (reply == null || reply.isBlank() ? "" : reply + "\n\n") + line)
                .orElse(reply);
    }
}
