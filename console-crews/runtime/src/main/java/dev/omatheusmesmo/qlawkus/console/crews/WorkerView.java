package dev.omatheusmesmo.qlawkus.console.crews;

import dev.omatheusmesmo.qlawkus.console.management.TimeLabel;
import java.util.List;

/**
 * One worker on a crew's detail page. {@code result} and {@code brief} come from the model and the orchestrator:
 * they are text, and the template escapes them.
 *
 * @param name          the task name
 * @param brief         the task brief
 * @param state         {@code Queued}, {@code Running}, {@code Done}, {@code Failed}, {@code Timed out} or {@code Cancelled}
 * @param tone          {@code ok} for done, {@code err} for failed or timed out, empty otherwise
 * @param grant         the access ceiling and the tools the worker was limited to
 * @param started       when the worker started, or null while queued
 * @param finished      when the worker settled, or null while it is still going
 * @param duration      elapsed time, empty while queued
 * @param result        the worker's answer, plain text
 * @param error         the type of the error that stopped the worker, if any
 * @param approvals     the owner's decisions on the worker's gated calls
 * @param tokens        tokens spent by this worker
 * @param share         the per-worker token share, or {@code 0} when unlimited
 * @param openQuestion  open question waiting on the owner, or null
 * @param pastQuestions bounded settled questions and answers for this worker
 * @param notes         bounded recorded owner notes for this worker
 * @param cancellable   whether this worker can be cancelled individually ({@code QUEUED} or {@code RUNNING})
 * @param retryable     whether this worker can be retried ({@code FAILED} or {@code TIMEOUT})
 */
public record WorkerView(String name, String brief, String state, String tone, String grant, TimeLabel started,
        TimeLabel finished, String duration, String result, String error, List<ApprovalLine> approvals,
        long tokens, long share, QuestionView openQuestion, List<QuestionView> pastQuestions, List<NoteView> notes,
        boolean cancellable, boolean retryable) {

    public WorkerView {
        approvals = List.copyOf(approvals);
        pastQuestions = pastQuestions == null ? List.of() : List.copyOf(pastQuestions);
        notes = notes == null ? List.of() : List.copyOf(notes);
    }

    public WorkerView(String name, String brief, String state, String tone, String grant, TimeLabel started,
            TimeLabel finished, String duration, String result, String error, List<ApprovalLine> approvals,
            long tokens, long share) {
        this(name, brief, state, tone, grant, started, finished, duration, result, error, approvals, tokens, share,
                null, List.of(), List.of(), false, false);
    }

    public WorkerView(String name, String brief, String state, String tone, String grant, TimeLabel started,
            TimeLabel finished, String duration, String result, String error, List<ApprovalLine> approvals) {
        this(name, brief, state, tone, grant, started, finished, duration, result, error, approvals, 0L, 0L,
                null, List.of(), List.of(), false, false);
    }
}
