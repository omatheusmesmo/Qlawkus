package dev.omatheusmesmo.qlawkus.task;

import java.util.Map;

/**
 * Optional SPI implemented by {@code qlawkus-specialists} to validate and launch confirmed crew templates
 * from scheduled tasks without running an intermediate agent turn.
 */
public interface ScheduledCrewStarter {

    void validate(String templateId, Map<String, String> values);

    String start(String templateId, Map<String, String> values, String memoryId, TaskDestination destination);

    boolean isActive(String crewId);
}
