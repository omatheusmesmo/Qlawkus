package dev.omatheusmesmo.qlawkus.triggers;

/** The body of a 202: the run that was started. The reply itself goes to the owner's chat. */
public record TriggerAccepted(String runId) {
}
