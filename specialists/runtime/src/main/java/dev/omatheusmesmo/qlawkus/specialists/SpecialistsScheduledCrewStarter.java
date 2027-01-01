package dev.omatheusmesmo.qlawkus.specialists;

import java.util.Map;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.task.PastRun;
import dev.omatheusmesmo.qlawkus.task.ScheduledCrewStarter;
import dev.omatheusmesmo.qlawkus.task.TaskDestination;

/**
 * Bridges {@code client}'s {@link ScheduledCrewStarter} SPI to {@link CrewTemplateService} and {@link CrewService}
 * so scheduled tasks backed by a confirmed crew template start a crew directly without an intermediate model turn.
 */
@ApplicationScoped
public class SpecialistsScheduledCrewStarter implements ScheduledCrewStarter {

    private final CrewTemplateService templates;
    private final CrewService crews;

    @Inject
    public SpecialistsScheduledCrewStarter(CrewTemplateService templates, CrewService crews) {
        this.templates = templates;
        this.crews = crews;
    }

    @Override
    public void validate(String templateId, Map<String, String> values) {
        try {
            templates.validateForSchedule(templateId, values);
        } catch (SpecialistProblem failure) {
            if (failure.status() == 400 || failure.status() == 404) {
                throw new IllegalArgumentException(failure.getMessage(), failure);
            }
            throw new IllegalStateException(failure.getMessage(), failure);
        }
    }

    @Override
    public String start(String templateId, Map<String, String> values, String memoryId, TaskDestination destination) {
        return start(templateId, values, memoryId, destination, null);
    }

    @Override
    public String start(String templateId, Map<String, String> values, String memoryId, TaskDestination destination,
            String taskId) {
        try {
            CrewOrigin origin = TaskDestination.CONVERSATION.equals(destination)
                    ? CrewOrigin.ofSchedule(memoryId, "rest", null, taskId)
                    : CrewOrigin.ofSchedule(memoryId, destination.providerId(), destination.chatId(), taskId);
            Crew crew = templates.run(templateId, values, origin, null, false);
            return crew.id();
        } catch (SpecialistProblem failure) {
            throw new IllegalStateException(failure.getMessage(), failure);
        }
    }

    @Override
    public boolean isActive(String crewId) {
        return crews.isActive(crewId);
    }

    @Override
    public Optional<String> activeCrew(String taskId) {
        return crews.activeCrewForTask(taskId);
    }

    @Override
    public Optional<PastRun> finished(String crewId) {
        try {
            return pastRun(crews.status(crewId));
        } catch (SpecialistProblem missing) {
            return Optional.empty();
        }
    }

    /** A crew counts once all its workers have ended and one of them did its work, and the owner's request is known. */
    static Optional<PastRun> pastRun(Crew crew) {
        boolean worked = crew.workers().stream().anyMatch(worker -> worker.state() == WorkerState.DONE);
        if (!crew.settled() || !worked || crew.request() == null) {
            return Optional.empty();
        }
        CrewOrigin origin = crew.origin();
        TaskDestination destination = origin.hasChat()
                ? new TaskDestination(origin.providerId(), origin.chatId())
                : TaskDestination.CONVERSATION;
        return Optional.of(new PastRun(crew.request(), origin.memoryId(), destination));
    }
}
