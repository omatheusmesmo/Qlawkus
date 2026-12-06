package dev.omatheusmesmo.qlawkus.specialists;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * System-written facts about a crew worker for closing frames and finish cards. Values come from the board, never
 * from model text.
 */
final class CrewWorkerOutline {

    private CrewWorkerOutline() {
    }

    static String started(CrewWorker worker) {
        return worker.startedAt() == null ? "no" : "yes";
    }

    static String ran(CrewWorker worker) {
        if (worker.startedAt() == null || worker.finishedAt() == null) {
            return null;
        }
        Duration duration = Duration.between(worker.startedAt(), worker.finishedAt());
        if (duration.isNegative() || duration.isZero()) {
            return null;
        }
        long totalSeconds = duration.toSeconds();
        if (totalSeconds < 1) {
            return null;
        }
        long minutes = duration.toMinutes();
        long seconds = duration.minusMinutes(minutes).getSeconds();
        if (minutes > 0) {
            return minutes + "m" + seconds + "s";
        }
        return seconds + "s";
    }

    static String stopped(CrewWorker worker, Crew crew, boolean crewCancelled) {
        if (worker.state() == WorkerState.DONE) {
            return null;
        }
        if (worker.state() == WorkerState.TIMEOUT) {
            return "timeout";
        }
        if (crew != null && crew.stopReason() == Crew.StopReason.BUDGET && worker.startedAt() != null) {
            return "budget";
        }
        if (stoppedByShare(worker, crew)) {
            return "token share";
        }
        if (worker.state() == WorkerState.INTERRUPTED) {
            return "interrupted";
        }
        if (crewCancelled || worker.state() == WorkerState.CANCELLED) {
            return "cancel";
        }
        return null;
    }

    static boolean stoppedByShare(CrewWorker worker, Crew crew) {
        return worker.state() == WorkerState.CANCELLED
                && "budget".equals(worker.error())
                && (crew == null || crew.stopReason() != Crew.StopReason.BUDGET);
    }

    static String waitedOn(CrewWorker worker, Crew crew) {
        if (worker.startedAt() != null || worker.after().isEmpty()) {
            return null;
        }
        Map<String, CrewWorker> byName = new HashMap<>();
        for (CrewWorker candidate : crew.workers()) {
            byName.put(candidate.name(), candidate);
        }
        List<String> waiting = new ArrayList<>();
        for (String dependency : worker.after()) {
            CrewWorker predecessor = byName.get(dependency);
            if (predecessor != null && predecessor.state() != WorkerState.DONE) {
                waiting.add(dependency);
            }
        }
        return waiting.isEmpty() ? null : String.join(",", waiting);
    }

    static String cardLabel(CrewWorker worker, Crew crew, boolean crewCancelled) {
        return cardLabel(worker, crew, crewCancelled, 0L);
    }

    static String cardLabel(CrewWorker worker, Crew crew, boolean crewCancelled, long workerShare) {
        StringBuilder label = new StringBuilder(worker.name()).append(" (").append(worker.state());
        String ran = ran(worker);
        if (ran != null) {
            label.append(", ran ").append(ran);
        }
        String stopped = stopped(worker, crew, crewCancelled);
        if (stopped != null) {
            label.append(", stopped: ").append(stopped);
        }
        String waited = waitedOn(worker, crew);
        if (waited != null) {
            label.append(", waited on ").append(waited);
        }
        if (workerShare > 0) {
            label.append(", ").append(worker.tokens()).append('/').append(workerShare).append(" tokens");
        } else if (worker.tokens() > 0) {
            label.append(", ").append(worker.tokens()).append(" tokens");
        }
        label.append(')');
        return label.toString();
    }

    static String attributeBlock(CrewWorker worker, Crew crew, boolean crewCancelled) {
        StringBuilder attrs = new StringBuilder();
        attrs.append(" started=\"").append(started(worker)).append('"');
        String ran = ran(worker);
        if (ran != null) {
            attrs.append(" ran=\"").append(ran).append('"');
        }
        String stopped = stopped(worker, crew, crewCancelled);
        if (stopped != null) {
            attrs.append(" stopped=\"").append(stopped).append('"');
        }
        String waited = waitedOn(worker, crew);
        if (waited != null) {
            attrs.append(" waited-on=\"").append(waited).append('"');
        }
        return attrs.toString();
    }
}
