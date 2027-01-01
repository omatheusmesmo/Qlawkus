package dev.omatheusmesmo.qlawkus.console;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import dev.omatheusmesmo.qlawkus.autonomy.AutonomyPause;
import dev.omatheusmesmo.qlawkus.console.management.TimeLabel;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;

/** The pause of autonomous work as the shared layout and the pages show it. */
@Named("consoleAutonomy")
@ApplicationScoped
public class ConsoleAutonomy {

    private final AutonomyPause pause;
    private final DynamicTaskScheduler tasks;

    @Inject
    public ConsoleAutonomy(AutonomyPause pause, DynamicTaskScheduler tasks) {
        this.pause = pause;
        this.tasks = tasks;
    }

    public boolean isPaused() {
        return pause.paused();
    }

    /** Whether the agent paused itself because the saved state could not be read. */
    public boolean isUnreadable() {
        return pause.status().unreadable();
    }

    public TimeLabel getSince() {
        return TimeLabel.of(pause.status().since(), tasks.zone());
    }

    /** What did not start, by source, or an empty text. */
    public String getSkipped() {
        return pause.status().skippedText();
    }
}
