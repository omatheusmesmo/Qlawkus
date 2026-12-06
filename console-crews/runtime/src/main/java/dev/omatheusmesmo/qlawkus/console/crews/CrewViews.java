package dev.omatheusmesmo.qlawkus.console.crews;

import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.console.management.TimeLabel;
import dev.omatheusmesmo.qlawkus.specialists.Crew;
import dev.omatheusmesmo.qlawkus.specialists.CrewApproval;
import dev.omatheusmesmo.qlawkus.specialists.CrewGrant;
import dev.omatheusmesmo.qlawkus.specialists.CrewOrigin;
import dev.omatheusmesmo.qlawkus.specialists.CrewWorker;
import dev.omatheusmesmo.qlawkus.specialists.WorkerState;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Turns crews from the board into the rows and views the Crews pages render. It holds no state and does no
 * I/O: the board is read by the resource, and every string here is data the template escapes.
 */
final class CrewViews {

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
                duration(crewDuration(crew, now)), summary(crew), origin(crew.origin()), workers);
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
        return new WorkerView(worker.name(), worker.brief(), label(worker.state()), tone(worker.state()),
                grant(worker.grant()), TimeLabel.of(worker.startedAt(), zone), TimeLabel.of(worker.finishedAt(), zone),
                workerDuration(worker, now), orEmpty(worker.result()), worker.error(), approvals,
                worker.tokens(), workerShare);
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
        Instant end = active(crew) ? now : crew.workers().stream().map(CrewWorker::finishedAt).filter(Objects::nonNull)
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
