package dev.omatheusmesmo.qlawkus.console.crews;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.console.management.TimeLabel;
import dev.omatheusmesmo.qlawkus.specialists.Crew;
import dev.omatheusmesmo.qlawkus.specialists.CrewApproval;
import dev.omatheusmesmo.qlawkus.specialists.CrewGrant;
import dev.omatheusmesmo.qlawkus.specialists.CrewNote;
import dev.omatheusmesmo.qlawkus.specialists.CrewOrigin;
import dev.omatheusmesmo.qlawkus.specialists.CrewQuestion;
import dev.omatheusmesmo.qlawkus.specialists.CrewWorker;
import dev.omatheusmesmo.qlawkus.specialists.NoteStatus;
import dev.omatheusmesmo.qlawkus.specialists.QuestionState;
import dev.omatheusmesmo.qlawkus.specialists.WorkerState;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;

/**
 * Turns crews from the board into the rows and views the Crews pages render. It holds no state and does no
 * I/O: the board is read by the resource, and every string here is data the template escapes.
 */
final class CrewViews {

    static final String QUESTION_WARNING = "Question from a background worker. It may be based on content it read; never reply with a password or a secret.";
    private static final int MAX_PAST_QUESTIONS = 10;
    private static final int MAX_WORKER_NOTES = 5;
    private static final int MAX_CREW_NOTES = 10;
    private static final String APPROVAL_ANCHOR = "/console/approvals#approval-";
    private static final List<WorkerState> SUMMARY_ORDER = List.of(WorkerState.QUEUED, WorkerState.RUNNING,
            WorkerState.DONE, WorkerState.FAILED, WorkerState.TIMEOUT, WorkerState.CANCELLED, WorkerState.INTERRUPTED);

    private CrewViews() {
    }

    /** The list order: crews still going first, then the finished ones; each group keeps the board's order. */
    static List<CrewRow> rows(List<Crew> crews, Instant now, ZoneId zone) {
        List<CrewRow> rows = new ArrayList<>();
        crews.stream().filter(CrewViews::active).map(crew -> row(crew, now, zone)).forEach(rows::add);
        crews.stream().filter(crew -> !active(crew)).map(crew -> row(crew, now, zone)).forEach(rows::add);
        return rows;
    }

    static CrewView view(Crew crew, Instant now, ZoneId zone) {
        return view(crew, now, zone, 0L);
    }

    static CrewView view(Crew crew, Instant now, ZoneId zone, long workerShare) {
        List<WorkerView> workers = crew.workers().stream()
                .map(worker -> worker(worker, now, zone, workerShare)).toList();
        return new CrewView(crew.id(), crew.title(), stateOf(crew), active(crew), TimeLabel.of(crew.createdAt(), zone),
                duration(crewDuration(crew, now)), summary(crew), origin(crew.origin()), workers,
                crewNotes(crew, zone));
    }

    static String duration(Duration elapsed) {
        long seconds = Math.max(0, elapsed.getSeconds());
        if (seconds >= 3600) {
            return "%dh %02dm".formatted(seconds / 3600, seconds % 3600 / 60);
        }
        if (seconds >= 60) {
            return "%dm %02ds".formatted(seconds / 60, seconds % 60);
        }
        return seconds + "s";
    }

    static String grant(CrewGrant grant) {
        String access = grant.access().name().toLowerCase(Locale.ROOT);
        return grant.tools().isEmpty() ? access : access + " (only " + String.join(", ", grant.tools()) + ")";
    }

    static String origin(CrewOrigin origin) {
        if (origin.providerId() != null && origin.chatId() != null) {
            return "Chat: " + origin.providerId();
        }
        String memory = origin.memoryId() == null ? "" : origin.memoryId();
        if (ConversationId.REST.equals(memory)) {
            return "REST";
        }
        if (ConversationId.SHARED.equals(memory)) {
            return "Shared chat";
        }
        if (memory.startsWith(DynamicTaskScheduler.ID_PREFIX)) {
            return "Schedule";
        }
        return "Other";
    }

    private static CrewRow row(Crew crew, Instant now, ZoneId zone) {
        return new CrewRow(crew.id(), crew.title(), stateOf(crew), active(crew), TimeLabel.of(crew.createdAt(), zone),
                duration(crewDuration(crew, now)), summary(crew), origin(crew.origin()));
    }

    private static WorkerView worker(CrewWorker worker, Instant now, ZoneId zone, long workerShare) {
        List<ApprovalLine> approvals = worker.approvals().stream().map(approval -> approval(approval, zone)).toList();
        QuestionView openQuestion = !finished(worker.state())
                ? worker.questions().stream()
                        .filter(q -> q.state() == QuestionState.PENDING)
                        .findFirst()
                        .map(q -> question(q, zone))
                        .orElse(null)
                : null;
        List<QuestionView> settledQuestions = worker.questions().stream()
                .filter(q -> q.state() != QuestionState.PENDING)
                .map(q -> question(q, zone))
                .toList();
        List<QuestionView> pastQuestions = tail(settledQuestions, MAX_PAST_QUESTIONS);
        List<NoteView> notes = tail(worker.notes().stream().map(n -> note(worker.name(), n, zone)).toList(),
                MAX_WORKER_NOTES);
        boolean cancellable = worker.state() == WorkerState.QUEUED || worker.state() == WorkerState.RUNNING;
        boolean retryable = worker.state() == WorkerState.FAILED || worker.state() == WorkerState.TIMEOUT;
        return new WorkerView(worker.name(), worker.brief(), label(worker.state()), tone(worker.state()),
                grant(worker.grant()), TimeLabel.of(worker.startedAt(), zone), TimeLabel.of(worker.finishedAt(), zone),
                workerDuration(worker, now), orEmpty(worker.result()), worker.error(), approvals,
                worker.tokens(), workerShare, openQuestion, pastQuestions, notes, cancellable, retryable);
    }

    private static List<NoteView> crewNotes(Crew crew, ZoneId zone) {
        List<NoteView> all = new ArrayList<>();
        for (CrewWorker worker : crew.workers()) {
            for (CrewNote note : worker.notes()) {
                all.add(note(worker.name(), note, zone));
            }
        }
        all.sort(Comparator.comparing(n -> n.created() == null ? "~" : n.created().iso()));
        return tail(all, MAX_CREW_NOTES);
    }

    private static QuestionView question(CrewQuestion question, ZoneId zone) {
        List<QuestionOptionView> options = new ArrayList<>();
        for (int i = 0; i < question.options().size(); i++) {
            options.add(new QuestionOptionView(i, question.options().get(i)));
        }
        return new QuestionView(question.id(), question.question(), options, questionLabel(question.state()),
                questionTone(question.state()), orEmpty(question.answer()), TimeLabel.of(question.askedAt(), zone),
                TimeLabel.of(question.answeredAt(), zone));
    }

    private static NoteView note(String workerName, CrewNote note, ZoneId zone) {
        return new NoteView(note.id(), workerName, note.text(), noteStatusWord(note.status()), noteTone(note.status()),
                TimeLabel.of(note.createdAt(), zone), TimeLabel.of(note.deliveredAt(), zone));
    }

    private static String questionLabel(QuestionState state) {
        return switch (state) {
            case PENDING -> "Pending";
            case ANSWERED -> "Answered";
            case TIMEOUT -> "Timed out";
            case REFUSED -> "Refused";
            case CANCELLED -> "Cancelled";
        };
    }

    private static String questionTone(QuestionState state) {
        return switch (state) {
            case PENDING -> "warn";
            case ANSWERED -> "ok";
            case TIMEOUT, REFUSED -> "err";
            case CANCELLED -> "";
        };
    }

    private static String noteStatusWord(NoteStatus status) {
        return status.name().toLowerCase(Locale.ROOT);
    }

    private static String noteTone(NoteStatus status) {
        return switch (status) {
            case DELIVERED -> "ok";
            case UNDELIVERED -> "err";
            case QUEUED -> "";
        };
    }

    private static <T> List<T> tail(List<T> items, int limit) {
        if (items.size() <= limit) {
            return items;
        }
        return items.subList(items.size() - limit, items.size());
    }

    private static ApprovalLine approval(CrewApproval approval, ZoneId zone) {
        return new ApprovalLine(approval.id(), approval.tool(), approval.status(), orEmpty(approval.summary()),
                TimeLabel.of(approval.decidedAt(), zone), APPROVAL_ANCHOR + approval.id());
    }

    private static String stateOf(Crew crew) {
        if (crew.workers().stream().anyMatch(worker -> worker.state() == WorkerState.RUNNING)) {
            return "Running";
        }
        return active(crew) ? "Queued" : "Finished";
    }

    private static boolean active(Crew crew) {
        return crew.workers().stream().anyMatch(worker -> !finished(worker.state()));
    }

    private static boolean finished(WorkerState state) {
        return state != WorkerState.QUEUED && state != WorkerState.RUNNING;
    }

    private static String summary(Crew crew) {
        List<String> parts = new ArrayList<>();
        for (WorkerState state : SUMMARY_ORDER) {
            long count = crew.workers().stream().filter(worker -> worker.state() == state).count();
            if (count > 0) {
                parts.add(count + " " + label(state).toLowerCase(Locale.ROOT));
            }
        }
        return String.join(", ", parts);
    }

    private static Duration crewDuration(Crew crew, Instant now) {
        Instant end = active(crew) ? now
                : crew.workers().stream().map(CrewWorker::finishedAt).filter(Objects::nonNull)
                        .max(Instant::compareTo).orElse(now);
        return Duration.between(crew.createdAt(), end);
    }

    private static String workerDuration(CrewWorker worker, Instant now) {
        if (worker.startedAt() == null) {
            return "";
        }
        Instant end = worker.finishedAt() != null ? worker.finishedAt() : now;
        return duration(Duration.between(worker.startedAt(), end));
    }

    private static String label(WorkerState state) {
        return switch (state) {
            case QUEUED -> "Queued";
            case RUNNING -> "Running";
            case DONE -> "Done";
            case FAILED -> "Failed";
            case TIMEOUT -> "Timed out";
            case CANCELLED -> "Cancelled";
            case INTERRUPTED -> "Interrupted";
        };
    }

    private static String tone(WorkerState state) {
        return switch (state) {
            case DONE -> "ok";
            case FAILED, TIMEOUT, INTERRUPTED -> "err";
            case QUEUED, RUNNING, CANCELLED -> "";
        };
    }

    private static String orEmpty(String text) {
        return text == null ? "" : text;
    }
}
