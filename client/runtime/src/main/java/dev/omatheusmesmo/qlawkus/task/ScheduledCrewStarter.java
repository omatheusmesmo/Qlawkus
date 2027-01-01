package dev.omatheusmesmo.qlawkus.task;

import java.util.Map;
import java.util.Optional;

/**
 * Optional SPI implemented by {@code qlawkus-specialists} to validate and launch confirmed crew templates
 * from scheduled tasks without running an intermediate agent turn.
 */
public interface ScheduledCrewStarter {

    void validate(String templateId, Map<String, String> values);

    String start(String templateId, Map<String, String> values, String memoryId, TaskDestination destination);

    default String start(String templateId, Map<String, String> values, String memoryId, TaskDestination destination,
            String taskId) {
        return start(templateId, values, memoryId, destination);
    }

    boolean isActive(String crewId);

    /** The id of an active crew started by scheduled task {@code taskId}, read from stored crews as well as memory. */
    default Optional<String> activeCrew(String taskId) {
        return Optional.empty();
    }

    /** The request and chat of crew {@code crewId} once all its workers have finished, empty otherwise. */
    default Optional<PastRun> finished(String crewId) {
        return Optional.empty();
    }
}
