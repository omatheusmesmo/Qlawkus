package dev.omatheusmesmo.qlawkus.console.crews;

import dev.omatheusmesmo.qlawkus.console.management.TimeLabel;
import java.util.List;

/**
 * One worker on a crew's detail page. {@code result} and {@code brief} come from the model and the orchestrator:
 * they are text, and the template escapes them.
 *
 * @param name      the task name
 * @param brief     the task brief
 * @param state     {@code Queued}, {@code Running}, {@code Done}, {@code Failed}, {@code Timed out} or {@code Cancelled}
 * @param tone      {@code ok} for done, {@code err} for failed or timed out, empty otherwise
 * @param grant     the access ceiling and the tools the worker was limited to
 * @param started   when the worker started, or null while queued
 * @param finished  when the worker settled, or null while it is still going
 * @param duration  elapsed time, empty while queued
 * @param result    the worker's answer, plain text
 * @param error     the type of the error that stopped the worker, if any
 * @param approvals the owner's decisions on the worker's gated calls
 * @param tokens    tokens spent by this worker
 * @param share     the per-worker token share, or {@code 0} when unlimited
 */
public record WorkerView(String name, String brief, String state, String tone, String grant, TimeLabel started,
        TimeLabel finished, String duration, String result, String error, List<ApprovalLine> approvals,
        long tokens, long share) {

    public WorkerView {
        approvals = List.copyOf(approvals);
    }

    public WorkerView(String name, String brief, String state, String tone, String grant, TimeLabel started,
            TimeLabel finished, String duration, String result, String error, List<ApprovalLine> approvals) {
        this(name, brief, state, tone, grant, started, finished, duration, result, error, approvals, 0L, 0L);
    }
}
