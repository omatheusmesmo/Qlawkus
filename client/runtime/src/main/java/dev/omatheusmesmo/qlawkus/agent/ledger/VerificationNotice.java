package dev.omatheusmesmo.qlawkus.agent.ledger;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;

/**
 * Writes, from program state, the line that tells the owner a conversation's last build or test run is still
 * failing. A model reports success because the last thing it did worked, so the line is appended to the reply
 * after the model's text rather than asked of the model. The failing line comes from the {@link TaskLedgers}, which
 * redacted it when the run was recorded.
 */
@ApplicationScoped
public class VerificationNotice {

    private final TaskLedgers ledgers;
    private final boolean enabled;

    @Inject
    public VerificationNotice(TaskLedgers ledgers, AgentConfig config) {
        this(ledgers, config.verification().appendFailure());
    }

    public VerificationNotice(TaskLedgers ledgers, boolean enabled) {
        this.ledgers = ledgers;
        this.enabled = enabled;
    }

    /**
     * The line for {@code memoryId}, or nothing when the setting is off, no verification ran or the last one
     * passed.
     */
    public Optional<String> line(Object memoryId) {
        if (!enabled || memoryId == null) {
            return Optional.empty();
        }
        return ledgers.snapshot(memoryId).flatMap(TaskLedger.Snapshot::lastVerification)
                .filter(run -> !run.passed())
                .map(run -> "Last verification still failing: " + run.kind()
                        + (run.failingLine().isEmpty() ? "" : ": " + run.failingLine()) + ".");
    }

    /** The reply with the line after it, or the reply unchanged when there is no line. */
    public String append(Object memoryId, String reply) {
        return line(memoryId).map(line -> (reply == null || reply.isBlank() ? "" : reply + "\n\n") + line)
                .orElse(reply);
    }
}
