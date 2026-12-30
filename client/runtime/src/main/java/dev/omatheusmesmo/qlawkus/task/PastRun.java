package dev.omatheusmesmo.qlawkus.task;

/**
 * A finished request that can be scheduled again.
 *
 * @param request what was asked
 * @param memoryId the conversation it was asked in
 * @param destination where its answer went
 */
public record PastRun(String request, String memoryId, TaskDestination destination) {
}
