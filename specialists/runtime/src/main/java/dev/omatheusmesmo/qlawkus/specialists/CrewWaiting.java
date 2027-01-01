package dev.omatheusmesmo.qlawkus.specialists;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.waiting.WaitingAction;
import dev.omatheusmesmo.qlawkus.waiting.WaitingItem;
import dev.omatheusmesmo.qlawkus.waiting.WaitingKind;
import dev.omatheusmesmo.qlawkus.waiting.WaitingSource;

/** Crew questions, failed crews and crews a restart interrupted, one entry per crew except questions. */
@ApplicationScoped
public class CrewWaiting implements WaitingSource {

    private final CrewService crews;

    @Inject
    public CrewWaiting(CrewService crews) {
        this.crews = crews;
    }

    @Override
    public List<WaitingItem> waiting() {
        return items(crews.list());
    }

    static List<WaitingItem> items(List<Crew> crews) {
        List<WaitingItem> items = new ArrayList<>();
        for (Crew crew : crews) {
            items.addAll(of(crew));
        }
        return items;
    }

    private static List<WaitingItem> of(Crew crew) {
        List<WaitingItem> items = new ArrayList<>();
        boolean interrupted = crew.workers().stream().anyMatch(worker -> worker.state() == WorkerState.INTERRUPTED);
        boolean stopped = crew.settled()
                && crew.workers().stream()
                        .anyMatch(worker -> worker.state() == WorkerState.FAILED || worker.state() == WorkerState.TIMEOUT)
                && !interrupted;
        if (interrupted) {
            items.add(interrupted(crew));
        } else if (stopped) {
            items.add(stopped(crew));
        }
        for (CrewWorker worker : crew.workers()) {
            if (worker.state() != WorkerState.RUNNING) {
                continue;
            }
            for (CrewQuestion question : worker.questions()) {
                if (question.state() == QuestionState.PENDING) {
                    items.add(question(crew, question));
                }
            }
        }
        return items;
    }

    private static WaitingItem question(Crew crew, CrewQuestion question) {
        return new WaitingItem(WaitingKind.CREW_QUESTION, crew.id() + "/" + question.id(), question.askedAt(),
                question.question(), "/console/crews/" + crew.id(),
                List.of(new WaitingAction("answer", "POST",
                        "/console/crews/" + crew.id() + "/questions/" + question.id() + "/answer")),
                false);
    }

    private static WaitingItem stopped(Crew crew) {
        CrewWorker failed = crew.workers().stream()
                .filter(worker -> worker.state() == WorkerState.FAILED || worker.state() == WorkerState.TIMEOUT)
                .findFirst().orElseThrow();
        return new WaitingItem(WaitingKind.CREW_STOPPED, crew.id(), since(crew, failed), summary(crew),
                "/console/crews/" + crew.id(),
                List.of(new WaitingAction("retry", "POST",
                        "/console/crews/" + crew.id() + "/workers/" + failed.name() + "/retry")),
                true);
    }

    private static WaitingItem interrupted(Crew crew) {
        CrewWorker worker = crew.workers().stream()
                .filter(candidate -> candidate.state() == WorkerState.INTERRUPTED)
                .findFirst().orElseThrow();
        return new WaitingItem(WaitingKind.INTERRUPTED, crew.id(), since(crew, worker), summary(crew),
                "/console/crews/" + crew.id(), List.of(), true);
    }

    private static Instant since(Crew crew, CrewWorker worker) {
        if (worker.finishedAt() != null) {
            return worker.finishedAt();
        }
        return crew.createdAt();
    }

    private static String summary(Crew crew) {
        long stopped = crew.workers().stream()
                .filter(worker -> worker.state() == WorkerState.FAILED || worker.state() == WorkerState.TIMEOUT)
                .count();
        long interrupted = crew.workers().stream().filter(worker -> worker.state() == WorkerState.INTERRUPTED).count();
        int workers = crew.workers().size();
        return interrupted > 0
                ? crew.title() + ": " + interrupted + " of " + workers + " interrupted"
                : crew.title() + ": " + stopped + " of " + workers + " stopped";
    }
}
