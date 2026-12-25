package dev.omatheusmesmo.qlawkus.agent.ledger;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;

/**
 * Answers {@code /status} (or bare {@code /btw}) and configured live status phrases directly from
 * the running {@link AgentTurn} and the conversation's {@link TaskLedger} without invoking a model
 * or appending to conversation memory.
 */
@ApplicationScoped
public class TaskStatusService {

    private static final Pattern TRAILING_PUNCTUATION = Pattern.compile("[?!.]+$");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final int LIVE_TOOLS_SHOWN = 6;
    private static final int IDLE_LINES_SHOWN = 3;

    private final Set<String> normalizedPhrases;
    private final TaskLedgers ledgers;

    @Inject
    public TaskStatusService(AgentConfig config, TaskLedgers ledgers) {
        this(config.status().phrases(), ledgers);
    }

    public TaskStatusService(List<String> phrases, TaskLedgers ledgers) {
        this.normalizedPhrases = phrases == null ? Set.of()
                : phrases.stream()
                        .map(TaskStatusService::normalizePhrase)
                        .filter(phrase -> !phrase.isEmpty())
                        .collect(Collectors.toUnmodifiableSet());
        this.ledgers = ledgers;
    }

    /**
     * Whether {@code text} is {@code /status} or bare {@code /btw}, alone, in any case, with or
     * without a Telegram {@code @bot} suffix. {@code /btw <question>} with arguments is left free
     * for side-question handling.
     */
    public static boolean isStatusCommand(String text) {
        if (text == null) {
            return false;
        }
        String trimmed = text.strip().toLowerCase(Locale.ROOT);
        return isBareSlash(trimmed, "/status") || isBareSlash(trimmed, "/btw");
    }

    /**
     * Whether {@code text} matches one of the configured natural-language status phrases after
     * normalizing whitespace, case and trailing punctuation.
     */
    public boolean matchesStatusPhrase(String text) {
        String normalized = normalizePhrase(text);
        return !normalized.isEmpty() && normalizedPhrases.contains(normalized);
    }

    /**
     * Answers {@code /status} regardless of turn state, or a configured phrase while a turn is open
     * for {@code conversation}. When no turn is running, free text returns empty so it proceeds as a
     * normal message.
     */
    public Optional<String> tryAnswer(String conversation, String text) {
        if (isStatusCommand(text)) {
            return Optional.of(status(conversation));
        }
        if (conversation != null && AgentTurn.forConversation(conversation).isPresent() && matchesStatusPhrase(text)) {
            return Optional.of(status(conversation));
        }
        return Optional.empty();
    }

    /** Renders the current running status (or idle summary of the last finished task) from program state. */
    public String status(String conversation) {
        Optional<AgentTurn> running = AgentTurn.forConversation(conversation);
        Optional<TaskLedger.Snapshot> snapshot = ledgers.snapshot(conversation);
        Optional<TaskLedger.LastTurn> lastTurn = ledgers.lastTurn(conversation);
        if (running.isPresent()) {
            return formatRunning(running.get(), snapshot, lastTurn);
        }
        return formatIdle(snapshot, lastTurn);
    }

    private String formatRunning(
            AgentTurn turn,
            Optional<TaskLedger.Snapshot> snapshot,
            Optional<TaskLedger.LastTurn> lastTurn) {
        List<String> lines = new ArrayList<>();
        List<String> liveTools = turn.tools();
        lines.add("Running (" + formatDuration(turn.elapsed()) + ", " + liveTools.size() + " tools run).");
        String request = turn.request().map(ledgers::sanitizeField)
                .filter(text -> !text.isEmpty())
                .orElseGet(() -> lastTurn.map(TaskLedger.LastTurn::request).orElse(""));
        if (!request.isEmpty()) {
            lines.add("Request: " + request);
        }
        if (snapshot.isPresent()) {
            appendLedgerDetails(lines, snapshot.get());
        } else if (!liveTools.isEmpty()) {
            int start = Math.max(0, liveTools.size() - LIVE_TOOLS_SHOWN);
            lines.add("Recent tools: " + String.join(", ", liveTools.subList(start, liveTools.size())));
        }
        return String.join("\n", lines);
    }

    private String formatIdle(Optional<TaskLedger.Snapshot> snapshot, Optional<TaskLedger.LastTurn> lastTurn) {
        List<String> lines = new ArrayList<>();
        lines.add("Nothing is running right now.");
        if (lastTurn.isPresent()) {
            TaskLedger.LastTurn previous = lastTurn.get();
            if (!previous.request().isEmpty()) {
                lines.add("Last request: " + previous.request());
            }
            if (!previous.outcome().isEmpty()) {
                lines.add("Last outcome: " + describeOutcome(previous.outcome()));
            }
        }
        snapshot.ifPresent(value -> appendLedgerDetails(lines, value));
        return String.join("\n", lines);
    }

    private static void appendLedgerDetails(List<String> lines, TaskLedger.Snapshot ledger) {
        ledger.lastVerification().ifPresent(run -> lines.add("Last verification: `" + run.kind() + "` "
                + (run.passed() ? "passed" : "failed") + " at step " + run.step()
                + (run.failingLine().isEmpty() ? "" : ": " + run.failingLine())));
        if (!ledger.filesEdited().isEmpty()) {
            List<TaskLedger.FileEdit> recent = ledger.filesEdited().reversed();
            int limit = Math.min(IDLE_LINES_SHOWN, recent.size());
            lines.add("Files edited: " + recent.subList(0, limit).stream()
                    .map(edit -> edit.path() + " (step " + edit.step() + ")")
                    .collect(Collectors.joining(", ")));
        }
        if (!ledger.commands().isEmpty()) {
            lines.add("Recent commands:");
            List<TaskLedger.Command> recent = ledger.commands().reversed();
            int limit = Math.min(IDLE_LINES_SHOWN, recent.size());
            for (int i = 0; i < limit; i++) {
                TaskLedger.Command cmd = recent.get(i);
                lines.add("- `" + cmd.line() + "` exit " + cmd.exitCode() + " (step " + cmd.step() + ")"
                        + (cmd.failingLine().isEmpty() ? "" : ": " + cmd.failingLine()));
            }
        }
        if (!ledger.created().isEmpty()) {
            lines.add("Created: " + String.join(", ", ledger.created()));
        }
    }

    private static String describeOutcome(String outcome) {
        return switch (outcome) {
            case "ok" -> "completed";
            case "error" -> "failed";
            default -> outcome;
        };
    }

    private static String formatDuration(Duration elapsed) {
        long totalSeconds = Math.max(0L, elapsed.toSeconds());
        if (totalSeconds < 60) {
            return totalSeconds + "s";
        }
        long minutes = totalSeconds / 60;
        long seconds = totalSeconds % 60;
        if (minutes < 60) {
            return minutes + "m " + seconds + "s";
        }
        long hours = minutes / 60;
        long remMinutes = minutes % 60;
        return hours + "h " + remMinutes + "m";
    }

    private static boolean isBareSlash(String trimmedLower, String command) {
        if (trimmedLower.equals(command)) {
            return true;
        }
        if (!trimmedLower.startsWith(command + "@")) {
            return false;
        }
        String suffix = trimmedLower.substring(command.length() + 1);
        return !suffix.isEmpty() && !WHITESPACE.matcher(suffix).find();
    }

    private static String normalizePhrase(String text) {
        if (text == null) {
            return "";
        }
        String collapsed = WHITESPACE.matcher(text.strip()).replaceAll(" ").toLowerCase(Locale.ROOT);
        return TRAILING_PUNCTUATION.matcher(collapsed).replaceFirst("").strip();
    }
}
