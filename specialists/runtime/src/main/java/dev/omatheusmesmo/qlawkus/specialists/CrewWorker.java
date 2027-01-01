package dev.omatheusmesmo.qlawkus.specialists;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * One worker on the board, with what it was granted, the model tier it runs on, the approvals decided for it,
 * any owner questions it raised, any owner notes targeted at it, its retry count, its git worktree, and whether
 * what it wrote may follow from content it read from outside. A failure keeps the type of the error only, never
 * its message, except for the tool call ceiling, whose text names the setting.
 */
@RegisterForReflection
public record CrewWorker(String name, String brief, CrewGrant grant, SpecialistsConfig.Tier model,
        List<String> after, boolean requiresSuccess, WorkerState state, Instant queuedAt, Instant startedAt,
        Instant finishedAt, String result, String error, List<CrewApproval> approvals, long tokens,
        List<CrewQuestion> questions, List<CrewNote> notes, int retries, boolean readOutside, CrewWorktree worktree,
        String specialist) {

    static final int MAX_NOTES = 5;
    private static final int MAX_APPROVALS = 20;
    private static final int MAX_QUESTIONS_STORED = 20;

    public CrewWorker {
        after = after == null ? List.of() : List.copyOf(after);
        approvals = approvals == null ? List.of() : List.copyOf(approvals);
        questions = questions == null ? List.of() : List.copyOf(questions);
        notes = notes == null ? List.of() : List.copyOf(notes);
    }

    public CrewWorker(String name, String brief, CrewGrant grant, SpecialistsConfig.Tier model,
            List<String> after, boolean requiresSuccess, WorkerState state, Instant queuedAt, Instant startedAt,
            Instant finishedAt, String result, String error, List<CrewApproval> approvals, long tokens,
            List<CrewQuestion> questions, List<CrewNote> notes, int retries, boolean readOutside,
            CrewWorktree worktree) {
        this(name, brief, grant, model, after, requiresSuccess, state, queuedAt, startedAt, finishedAt, result, error,
                approvals, tokens, questions, notes, retries, readOutside, worktree, null);
    }

    public CrewWorker(String name, String brief, CrewGrant grant, SpecialistsConfig.Tier model,
            List<String> after, boolean requiresSuccess, WorkerState state, Instant queuedAt, Instant startedAt,
            Instant finishedAt, String result, String error, List<CrewApproval> approvals, long tokens,
            List<CrewQuestion> questions, List<CrewNote> notes, int retries, boolean readOutside) {
        this(name, brief, grant, model, after, requiresSuccess, state, queuedAt, startedAt, finishedAt, result, error,
                approvals, tokens, questions, notes, retries, readOutside, null);
    }

    public CrewWorker(String name, String brief, CrewGrant grant, SpecialistsConfig.Tier model,
            List<String> after, boolean requiresSuccess, WorkerState state, Instant queuedAt, Instant startedAt,
            Instant finishedAt, String result, String error, List<CrewApproval> approvals, long tokens) {
        this(name, brief, grant, model, after, requiresSuccess, state, queuedAt, startedAt, finishedAt, result, error,
                approvals, tokens, List.of(), List.of(), 0, false);
    }

    public CrewWorker(String name, String brief, CrewGrant grant, SpecialistsConfig.Tier model,
            List<String> after, boolean requiresSuccess, WorkerState state, Instant queuedAt, Instant startedAt,
            Instant finishedAt, String result, String error, List<CrewApproval> approvals) {
        this(name, brief, grant, model, after, requiresSuccess, state, queuedAt, startedAt, finishedAt, result, error,
                approvals, 0L, List.of(), List.of(), 0, false);
    }

    public CrewWorker(String name, String brief, CrewGrant grant, SpecialistsConfig.Tier model, WorkerState state,
            Instant queuedAt, Instant startedAt, Instant finishedAt, String result, String error,
            List<CrewApproval> approvals) {
        this(name, brief, grant, model, List.of(), false, state, queuedAt, startedAt, finishedAt, result, error,
                approvals, 0L, List.of(), List.of(), 0, false);
    }

    static CrewWorker queued(String name, String brief, CrewGrant grant, SpecialistsConfig.Tier model, Instant at) {
        return queued(name, brief, grant, model, List.of(), false, at);
    }

    static CrewWorker queued(String name, String brief, CrewGrant grant, SpecialistsConfig.Tier model,
            List<String> after, boolean requiresSuccess, Instant at) {
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, WorkerState.QUEUED, at, null, null,
                null, null, List.of(), 0L, List.of(), List.of(), 0, false);
    }

    CrewWorker started(Instant at) {
        List<CrewNote> updatedNotes = notes.stream()
                .map(note -> note.status() == NoteStatus.QUEUED ? note.delivered(at) : note)
                .toList();
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, WorkerState.RUNNING, queuedAt, at,
                null, null, null, approvals, tokens, questions, updatedNotes, retries, readOutside, worktree,
                specialist);
    }

    CrewWorker finished(WorkerState outcome, Instant at, String output, String errorType) {
        List<CrewNote> updatedNotes = notes.stream()
                .map(CrewNote::undelivered)
                .toList();
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, outcome, queuedAt, startedAt, at,
                output, errorType, approvals, tokens, questions, updatedNotes, retries, readOutside, worktree,
                specialist);
    }

    CrewWorker retried(Instant at) {
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, WorkerState.QUEUED, at, null, null,
                null, null, approvals, tokens, questions, notes, retries + 1, false, worktree, specialist);
    }

    /** The worker once its last request showed the model content from outside, so what it wrote may follow from it. */
    CrewWorker withReadOutside() {
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, state, queuedAt, startedAt,
                finishedAt, result, error, approvals, tokens, questions, notes, retries, true, worktree, specialist);
    }

    CrewWorker withWorktree(CrewWorktree updated) {
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, state, queuedAt, startedAt,
                finishedAt, result, error, approvals, tokens, questions, notes, retries, readOutside, updated,
                specialist);
    }

    CrewWorker withSpecialist(String updated) {
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, state, queuedAt, startedAt,
                finishedAt, result, error, approvals, tokens, questions, notes, retries, readOutside, worktree,
                updated);
    }

    CrewWorker withTokens(long updatedTokens) {
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, state, queuedAt, startedAt,
                finishedAt, result, error, approvals, updatedTokens, questions, notes, retries, readOutside, worktree,
                specialist);
    }

    CrewWorker withApproval(CrewApproval approval) {
        List<CrewApproval> next = new ArrayList<>(approvals);
        next.removeIf(kept -> kept.id().equals(approval.id()));
        next.add(approval);
        List<CrewApproval> bounded = next.subList(Math.max(0, next.size() - MAX_APPROVALS), next.size());
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, state, queuedAt, startedAt,
                finishedAt, result, error, bounded, tokens, questions, notes, retries, readOutside, worktree,
                specialist);
    }

    CrewWorker withQuestion(CrewQuestion question) {
        List<CrewQuestion> next = new ArrayList<>(questions);
        boolean replaced = false;
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).id().equals(question.id())) {
                next.set(i, question);
                replaced = true;
                break;
            }
        }
        if (!replaced) {
            next.add(question);
        }
        List<CrewQuestion> bounded = next.subList(Math.max(0, next.size() - MAX_QUESTIONS_STORED), next.size());
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, state, queuedAt, startedAt,
                finishedAt, result, error, approvals, tokens, bounded, notes, retries, readOutside, worktree,
                specialist);
    }

    CrewWorker withNote(CrewNote note) {
        List<CrewNote> next = new ArrayList<>(notes);
        next.add(note);
        List<CrewNote> bounded = next.subList(Math.max(0, next.size() - MAX_NOTES), next.size());
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, state, queuedAt, startedAt,
                finishedAt, result, error, approvals, tokens, questions, bounded, retries, readOutside, worktree,
                specialist);
    }

    CrewWorker withDeliveredNotes(Instant at) {
        List<CrewNote> updatedNotes = notes.stream()
                .map(note -> note.status() == NoteStatus.QUEUED ? note.delivered(at) : note)
                .toList();
        return new CrewWorker(name, brief, grant, model, after, requiresSuccess, state, queuedAt, startedAt,
                finishedAt, result, error, approvals, tokens, questions, updatedNotes, retries, readOutside, worktree,
                specialist);
    }
}
