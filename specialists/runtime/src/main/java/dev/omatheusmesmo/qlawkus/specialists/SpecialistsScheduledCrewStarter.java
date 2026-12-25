package dev.omatheusmesmo.qlawkus.specialists;

import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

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
        try {
            CrewOrigin origin = TaskDestination.CONVERSATION.equals(destination)
                    ? new CrewOrigin(memoryId, "rest", null)
                    : new CrewOrigin(memoryId, destination.providerId(), destination.chatId());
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
}
