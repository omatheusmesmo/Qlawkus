package dev.omatheusmesmo.qlawkus.autonomy;

import java.util.Locale;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.PreModelHandler;

/**
 * The {@code /pause} message of the owner, on every channel and in the console. It is answered before the model sees it,
 * so a turn can neither read it as a request nor send one of its own.
 */
@ApplicationScoped
public class PauseCommand implements PreModelHandler {

    private static final String COMMAND = "/pause";
    private static final String USAGE = "Usage: /pause, /pause off or /pause status.";
    private static final String PAUSED = "Autonomous work is paused. No scheduled task, routine, heartbeat, new crew or "
            + "message between sessions starts until you write /pause off. What is already running finishes, and this chat "
            + "and the approvals keep working.";
    private static final String NOT_SAVED = " The pause could not be saved, so a restart would end it.";
    private static final String RESUMED = "Autonomous work is on again.";
    private static final String STILL_PAUSED = "The change could not be saved, so autonomous work stays paused.";
    private static final String RUNNING = "Autonomous work is on. Write /pause to stop it.";
    private static final String NOT_REPEATED = " They are not run now. A one-time task that came due is listed as missed.";

    private final AutonomyPause pause;

    @Inject
    public PauseCommand(AutonomyPause pause) {
        this.pause = pause;
    }

    @Override
    public boolean claims(String text) {
        if (text == null) {
            return false;
        }
        String message = text.strip();
        return message.regionMatches(true, 0, COMMAND, 0, COMMAND.length())
                && (message.length() == COMMAND.length() || Character.isWhitespace(message.charAt(COMMAND.length())));
    }

    @Override
    public String handle(String text) {
        String argument = text.strip().substring(COMMAND.length()).strip().toLowerCase(Locale.ROOT);
        return switch (argument) {
            case "" -> pause.pause() ? PAUSED : PAUSED + NOT_SAVED;
            case "off" -> off();
            case "status" -> status();
            default -> USAGE;
        };
    }

    private String off() {
        AutonomyStatus before = pause.status();
        if (!before.paused()) {
            return RUNNING;
        }
        return pause.resume() ? RESUMED + skipped(before, NOT_REPEATED) : STILL_PAUSED;
    }

    private String status() {
        AutonomyStatus status = pause.status();
        if (!status.paused()) {
            return RUNNING;
        }
        String cause = status.unreadable() ? "because its saved state could not be read" : "since " + status.since();
        return "Autonomous work is paused " + cause + ". Write /pause off to let it run."
                + skipped(status, "");
    }

    private static String skipped(AutonomyStatus status, String ending) {
        return status.skipped().isEmpty() ? "" : " Did not start: " + status.skippedText() + "." + ending;
    }
}
