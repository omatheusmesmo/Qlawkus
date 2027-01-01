package dev.omatheusmesmo.qlawkus.messaging.crew;

import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.crew.CrewInteraction;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;

/**
 * Handles {@code /answer <question id> <text>}, {@code /note <crew id> [worker] <text>},
 * {@code /retry [<crew id> <worker> [note]]}, button selections ({@code /qc <question id> <n>}), and direct replies
 * to worker question cards without invoking the coordinator model.
 */
@ApplicationScoped
public class CrewCommands {

    private static final Pattern SLASH_COMMAND = Pattern.compile("(?s)/(answer|note|qc|retry)(?:\\s+(.*))?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TWO_PART = Pattern.compile("(?s)(\\S++)\\s++(.+)");
    private static final String ANSWER_USAGE = "Usage: /answer <question id> <text>.";
    private static final String NOTE_USAGE = "Usage: /note <crew id> [worker] <text>.";
    private static final String RETRY_USAGE = "Usage: /retry [<crew id> <worker> [note]].";
    private static final String UNAVAILABLE = "Crews are unavailable in this distribution.";

    private final CrewInteraction direct;
    private final Instance<CrewInteraction> interactions;

    @Inject
    public CrewCommands(Instance<CrewInteraction> interactions) {
        this.direct = null;
        this.interactions = interactions;
    }

    CrewCommands(CrewInteraction direct) {
        this.direct = direct;
        this.interactions = null;
    }

    public static CrewCommands withDirect(CrewInteraction direct) {
        return new CrewCommands(direct);
    }

    public static boolean isCommand(String text) {
        return text != null && SLASH_COMMAND.matcher(text.strip()).matches();
    }

    /** Executes {@code /answer}, {@code /note}, or {@code /qc} after checking authorization. */
    public String handle(MessagingMessage message, Predicate<MessagingMessage> authorized) {
        if (!authorized.test(message)) {
            return "Not authorized.";
        }
        Matcher command = SLASH_COMMAND.matcher(message.text().strip());
        if (!command.matches()) {
            return ANSWER_USAGE;
        }
        CrewInteraction crew = resolve();
        if (crew == null) {
            return UNAVAILABLE;
        }
        String verb = command.group(1).toLowerCase();
        String rest = command.group(2) == null ? "" : command.group(2).strip();
        String actor = "messaging:" + message.providerId() + ":" + message.userId();
        return switch (verb) {
            case "answer" -> handleAnswer(crew, rest, actor);
            case "qc" -> handleOption(crew, rest, actor);
            case "note" -> handleNote(crew, rest, actor);
            case "retry" -> handleRetry(crew, rest, actor);
            default -> ANSWER_USAGE;
        };
    }

    /**
     * Routes a reply message to a waiting worker question when {@code replyToMessageId} matches a recorded
     * question card, or returns empty so ordinary replies reach the coordinator.
     */
    public Optional<String> tryHandleReply(MessagingMessage message, Predicate<MessagingMessage> authorized) {
        if (message.replyToMessageId() == null || message.replyToMessageId().isBlank()
                || message.text() == null || message.text().isBlank()) {
            return Optional.empty();
        }
        if (!authorized.test(message)) {
            return Optional.of("Not authorized.");
        }
        CrewInteraction crew = resolve();
        if (crew == null) {
            return Optional.empty();
        }
        String actor = "messaging:" + message.providerId() + ":" + message.userId();
        return crew.answerQuestionByMessageRef(message.providerId(), message.replyChatId(),
                message.replyToMessageId(), message.text().strip(), actor)
                .map(CrewInteraction.Outcome::message);
    }

    /**
     * Takes a plain message written where a crew talks as the answer to its question, when exactly one is waiting.
     * Returns empty for anything else, so the message reaches the coordinator.
     */
    public Optional<String> tryHandleThreadAnswer(MessagingMessage message, Predicate<MessagingMessage> authorized) {
        if (message.crewId().isBlank() || message.audio().isPresent() || !message.attachments().isEmpty()
                || message.text() == null || message.text().isBlank() || message.text().strip().startsWith("/")) {
            return Optional.empty();
        }
        if (!authorized.test(message)) {
            return Optional.of("Not authorized.");
        }
        CrewInteraction crew = resolve();
        if (crew == null) {
            return Optional.empty();
        }
        String actor = "messaging:" + message.providerId() + ":" + message.userId();
        return crew.answerOnlyPendingQuestion(message.crewId(), message.text().strip(), actor)
                .map(CrewInteraction.Outcome::message);
    }

    private static String handleAnswer(CrewInteraction crew, String rest, String actor) {
        Matcher parts = TWO_PART.matcher(rest);
        if (!parts.matches() || !CrewQuestionCallbacks.isValidId(parts.group(1))) {
            return ANSWER_USAGE;
        }
        return crew.answerQuestion(parts.group(1), parts.group(2).strip(), actor).message();
    }

    private static String handleOption(CrewInteraction crew, String rest, String actor) {
        Matcher parts = TWO_PART.matcher(rest);
        if (!parts.matches() || !CrewQuestionCallbacks.isValidId(parts.group(1))) {
            return ANSWER_USAGE;
        }
        int index;
        try {
            index = Integer.parseInt(parts.group(2).strip());
        } catch (NumberFormatException bad) {
            return ANSWER_USAGE;
        }
        return crew.answerQuestionOption(parts.group(1), index, actor).message();
    }

    private static String handleNote(CrewInteraction crew, String rest, String actor) {
        Matcher parts = TWO_PART.matcher(rest);
        if (!parts.matches()) {
            return NOTE_USAGE;
        }
        return crew.sendNote(parts.group(1), parts.group(2).strip(), actor).message();
    }

    private static String handleRetry(CrewInteraction crew, String rest, String actor) {
        if (rest.isBlank()) {
            return crew.retryWorker(null, null, null, actor).message();
        }
        Matcher parts = TWO_PART.matcher(rest);
        if (!parts.matches()) {
            return RETRY_USAGE;
        }
        String crewId = parts.group(1);
        String afterCrew = parts.group(2).strip();
        Matcher workerAndNote = TWO_PART.matcher(afterCrew);
        if (workerAndNote.matches()) {
            return crew.retryWorker(crewId, workerAndNote.group(1), workerAndNote.group(2).strip(), actor).message();
        }
        return crew.retryWorker(crewId, afterCrew, null, actor).message();
    }

    private CrewInteraction resolve() {
        if (direct != null) {
            return direct;
        }
        return interactions == null || interactions.isUnsatisfied() ? null : interactions.get();
    }
}
