package dev.omatheusmesmo.qlawkus.triggers;

/**
 * What one inbound request was answered with: the decision, and the id of the run it started when it was
 * accepted.
 */
public record TriggerResult(TriggerDecision decision, String runId) {

    static TriggerResult refused(TriggerDecision decision) {
        return new TriggerResult(decision, null);
    }
}
