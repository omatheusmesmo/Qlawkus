package dev.omatheusmesmo.qlawkus.routine;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.ViewOf;
import io.quarkus.scheduler.Scheduler;
import io.quarkus.scheduler.Trigger;

/** Lets the agent say what its routines do. They are configuration, so there is nothing here to change them. */
@QlawTool
@ApplicationScoped
public class RoutineTool {

    private final RoutineRunner routines;
    private final Scheduler scheduler;

    @Inject
    public RoutineTool(RoutineRunner routines, Scheduler scheduler) {
        this.routines = routines;
        this.scheduler = scheduler;
    }

    @ToolAccess(AccessClass.READ)
    @ViewOf("routine")
    @Tool("Show the weekly report and the Monday briefing without running them: whether each is on, when it is due, where "
            + "it goes and the whole prompt it runs. The owner sets them in the configuration.")
    public String viewRoutines() {
        return Arrays.stream(Routine.values()).map(routines::view).map(this::describe).collect(Collectors.joining("\n\n"));
    }

    private String describe(RoutineView view) {
        return "## %s | %s | next due %s | cron %s, %s | %s\nPrompt:\n%s".formatted(view.routine().title(),
                view.enabled() ? "on" : "off, so it does nothing when it is due",
                nextDue(view), view.cron(), view.timeZone(),
                view.destination().map(chat -> "goes to the owner's " + chat.providerId() + " chat, where they wrote last")
                        .orElse("no known chat, so it would not run until the owner writes in one"),
                view.prompt());
    }

    private String nextDue(RoutineView view) {
        Trigger job = scheduler.getScheduledJob(view.routine().job());
        Instant next = job == null ? null : job.getNextFireTime();
        return next == null ? "never" : next.atZone(ZoneId.of(view.timeZone())).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
    }
}
