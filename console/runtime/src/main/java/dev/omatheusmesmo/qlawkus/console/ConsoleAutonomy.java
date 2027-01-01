package dev.omatheusmesmo.qlawkus.console;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import dev.omatheusmesmo.qlawkus.agent.HeldMessages;
import dev.omatheusmesmo.qlawkus.agent.HeldMessagesStatus;
import dev.omatheusmesmo.qlawkus.autonomy.AutonomyPause;
import dev.omatheusmesmo.qlawkus.console.management.TimeLabel;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;

/** The pause of autonomous work as the shared layout and the pages show it. */
@Named("consoleAutonomy")
@ApplicationScoped
public class ConsoleAutonomy {

    private final AutonomyPause pause;
    private final DynamicTaskScheduler tasks;
    private final Instance<HeldMessages> messages;

    @Inject
    public ConsoleAutonomy(AutonomyPause pause, DynamicTaskScheduler tasks, Instance<HeldMessages> messages) {
        this.pause = pause;
        this.tasks = tasks;
        this.messages = messages;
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

    /** How many messages wait for the end of the quiet hours or for the limit. */
    public int getHeldMessages() {
        return messages().held();
    }

    /** Where they come from, such as {@code heartbeat 1, routine 2}. */
    public String getHeldOrigins() {
        return messages().originsText();
    }

    /** When the next of them goes, or null when none waits. */
    public TimeLabel getNextMessage() {
        return TimeLabel.of(messages().nextRelease(), tasks.zone());
    }

    private HeldMessagesStatus messages() {
        return messages.isResolvable() ? messages.get().status() : HeldMessagesStatus.NONE;
    }

    /** What did not start, by source, or an empty text. */
    public String getSkipped() {
        return pause.status().skippedText();
    }
}
