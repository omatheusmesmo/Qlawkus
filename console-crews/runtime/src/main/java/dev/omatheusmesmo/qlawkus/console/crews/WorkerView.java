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
 */
public record WorkerView(String name, String brief, String state, String tone, String grant, TimeLabel started,
        TimeLabel finished, String duration, String result, String error, List<ApprovalLine> approvals) {

    public WorkerView {
        approvals = List.copyOf(approvals);
    }
}
