package dev.omatheusmesmo.qlawkus.console.management;

import java.time.Instant;

import io.quarkus.qute.TemplateData;

/**
 * One line of the Upcoming card: what will run, whether the agent or a background job owns it, and
 * when. {@code kind} is {@code job} or {@code task} and only drives the label next to the time.
 */
@TemplateData
public record UpcomingRun(String label, String kind, Instant at, TimeLabel when) {

    /** Whether a pause of autonomous work holds the run. The background jobs are upkeep and go on. */
    public boolean agentTask() {
        return "task".equals(kind);
    }

    public String kindLabel() {
        return agentTask() ? "Agent task" : "Background job";
    }
}
