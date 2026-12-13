package dev.omatheusmesmo.qlawkus.agent.ledger;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.TextContent;
import dev.langchain4j.data.message.UserMessage;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Keeps one {@link TaskLedger} per conversation (keyed by chat memory id) and is its only writer: {@link #record}
 * turns a tool event into ledger entries by the tool's configured kind (read, edit or command), and nothing else
 * writes to it, so text the model produces never reaches the ledger. Command lines, failing lines and the request
 * pass through the same {@link SecretRedactor} as shell output.
 */
@ApplicationScoped
public class TaskLedgers {

    /**
     * The ledger configuration, as a value the unit tests can build without the config.
     */
    public record Settings(boolean enabled, List<String> readTools, List<String> editTools, List<String> commandTools,
            List<String> verificationCommands, int maxEntries, int maxFieldChars, int maxRenderChars,
            int maxConversations, int checkpointEveryRounds) {

        public Settings(boolean enabled, List<String> readTools, List<String> editTools, List<String> commandTools,
                List<String> verificationCommands, int maxEntries, int maxFieldChars, int maxRenderChars,
                int maxConversations) {
            this(enabled, readTools, editTools, commandTools, verificationCommands, maxEntries, maxFieldChars,
                    maxRenderChars, maxConversations, 25);
        }

        public static Settings defaults() {
            return new Settings(true, List.of("readFile"), List.of("writeFile", "editFile", "deleteFile"),
                    List.of("runCommand"),
                    List.of("mvn", "./mvnw", "mvnw", "gradle", "./gradlew", "gradlew", "npm test", "npm run test",
                            "yarn test", "pnpm test", "pytest", "python -m pytest", "go test", "cargo test",
                            "make test"),
                    8, 200, 1600, 256, 25);
        }

        static Settings from(AgentConfig config) {
            AgentConfig.Ledger ledger = config.ledger();
            int everyRounds = config.checkpoint() == null ? 0 : config.checkpoint().everyRounds();
            return new Settings(ledger.enabled(), List.copyOf(ledger.readTools()), List.copyOf(ledger.editTools()),
                    List.copyOf(ledger.commandTools()), List.copyOf(ledger.verificationCommands()),
                    ledger.maxEntries(), ledger.maxFieldChars(), ledger.maxRenderChars(),
                    ledger.maxConversations(), everyRounds);
        }
    }

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final Pattern EXIT_CODE = Pattern.compile("(?m)^Exit code: (-?\\d+)\\s*$");
    private static final Pattern FAILURE = Pattern.compile(
            "(?i)(\\bfail(ed|ure|ures|ing)?\\b|\\berror\\b|\\bexception\\b|expected:)");
    private static final Pattern NOISE = Pattern.compile("^(Exit code:|Duration:|stdout:|stderr:).*");
    private static final Pattern SEPARATOR = Pattern.compile("&&|\\|\\||;|\\|");
    private static final Pattern ENV_PREFIX = Pattern.compile("^([A-Za-z_][A-Za-z0-9_]*=\\S*\\s+)+");
    private static final Pattern CREATED_URL = Pattern.compile("https?://\\S+?/(?:pull|issues)/\\d+");
    private static final List<String> CREATE_COMMANDS = List.of("gh pr create", "gh issue create");

    private final Settings settings;
    private final SecretRedactor redactor;
    private final Map<String, TaskLedger> ledgers;

    @Inject
    public TaskLedgers(AgentConfig config, SecretRedactor redactor) {
        this(Settings.from(config), redactor);
    }

    public TaskLedgers(Settings settings, SecretRedactor redactor) {
        this.settings = settings;
        this.redactor = redactor;
        int max = settings.maxConversations();
        this.ledgers = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, TaskLedger> eldest) {
                return size() > max;
            }
        });
    }

    public boolean enabled() {
        return settings.enabled();
    }

    public boolean checkpointsEnabled() {
        return settings.checkpointEveryRounds() > 0;
    }

    public boolean trackingEnabled() {
        return settings.enabled() || checkpointsEnabled();
    }

    /**
     * Records one executed tool call of a conversation. Every call counts as a step; only the tools of a configured
     * kind add an entry.
     */
    public void record(Object memoryId, ToolExecutionRequest request, String result, boolean error) {
        if (!trackingEnabled() || memoryId == null || request == null || request.name() == null) {
            return;
        }
        String name = request.name();
        TaskLedger ledger = getOrCreate(memoryId);
        int step = ledger.nextStep();
        JsonNode arguments = arguments(request.arguments());
        if (settings.readTools().contains(name)) {
            text(arguments, "path").ifPresent(path -> ledger.read(
                    new TaskLedger.FileRead(field(path), TaskLedger.hash(result), step)));
        } else if (settings.editTools().contains(name)) {
            text(arguments, "path").ifPresent(path -> ledger.edited(new TaskLedger.FileEdit(field(path), step)));
        } else if (settings.commandTools().contains(name)) {
            recordCommand(ledger, step, commandLine(name, arguments), result, error);
        }
        if (checkpointsEnabled() && step % settings.checkpointEveryRounds() == 0) {
            ledger.recordCheckpoint(TaskCheckpoint.fromLedger(ledger.snapshot(), "", "", step));
        }
    }

    /**
     * Builds the latest checkpoint from the conversation's recorded tool state so compaction keeps objective, edits,
     * blockers and files without calling a model.
     */
    public Optional<TaskCheckpoint> checkpointForCompaction(Object memoryId, List<ChatMessage> history) {
        if (!checkpointsEnabled() || memoryId == null) {
            return Optional.empty();
        }
        TaskLedger ledger = ledgers.get(String.valueOf(memoryId));
        if (ledger == null || ledger.isEmpty()) {
            return Optional.empty();
        }
        String next = ledger.latestCheckpoint().map(TaskCheckpoint::next).orElse("");
        return Optional.of(TaskCheckpoint.fromLedger(ledger.snapshot(), request(history), next, ledger.currentStep()));
    }

    public Optional<TaskCheckpoint> latestCheckpoint(Object memoryId) {
        if (!checkpointsEnabled() || memoryId == null) {
            return Optional.empty();
        }
        TaskLedger ledger = ledgers.get(String.valueOf(memoryId));
        return ledger == null ? Optional.empty() : ledger.latestCheckpoint();
    }

    public List<Integer> checkpointRounds(Object memoryId) {
        if (!checkpointsEnabled() || memoryId == null) {
            return List.of();
        }
        TaskLedger ledger = ledgers.get(String.valueOf(memoryId));
        return ledger == null ? List.of() : ledger.checkpointRounds();
    }

    /**
     * Renders the conversation's ledger, with the latest user message of {@code history} as the request, or
     * nothing when the ledger is off or has no entry.
     */
    public Optional<String> render(Object memoryId, List<ChatMessage> history) {
        if (!settings.enabled() || memoryId == null) {
            return Optional.empty();
        }
        TaskLedger ledger = ledgers.get(String.valueOf(memoryId));
        if (ledger == null || ledger.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(TaskLedger.render(ledger.snapshot(), request(history), settings.maxRenderChars()));
    }

    /** Records that a turn started with {@code request}, keeping the redacted text without adding tool entries. */
    public void turnStarted(Object memoryId, String request) {
        if (!settings.enabled() || memoryId == null) {
            return;
        }
        getOrCreate(memoryId).turnStarted(sanitizeField(request));
    }

    /** Records the outcome of the turn that just finished for {@code memoryId}. */
    public void turnFinished(Object memoryId, String outcome) {
        if (!settings.enabled() || memoryId == null || outcome == null) {
            return;
        }
        TaskLedger ledger = ledgers.get(String.valueOf(memoryId));
        if (ledger != null) {
            ledger.turnFinished(sanitizeField(outcome));
        }
    }

    /** Returns the latest turn metadata recorded for {@code memoryId}, if any. */
    public Optional<TaskLedger.LastTurn> lastTurn(Object memoryId) {
        if (!settings.enabled() || memoryId == null) {
            return Optional.empty();
        }
        TaskLedger ledger = ledgers.get(String.valueOf(memoryId));
        return ledger == null ? Optional.empty() : ledger.lastTurn();
    }

    /** Redacts secrets and truncates {@code text} to the configured ledger field limit. */
    public String sanitizeField(String text) {
        return field(text == null ? "" : text.replaceAll("\\s+", " "));
    }

    private TaskLedger getOrCreate(Object memoryId) {
        return ledgers.computeIfAbsent(String.valueOf(memoryId), ignored -> new TaskLedger(settings.maxEntries()));
    }

    public Optional<TaskLedger.Snapshot> snapshot(Object memoryId) {
        TaskLedger ledger = memoryId == null ? null : ledgers.get(String.valueOf(memoryId));
        return ledger == null || ledger.isEmpty() ? Optional.empty() : Optional.of(ledger.snapshot());
    }

    public void clear(Object memoryId) {
        if (memoryId != null) {
            ledgers.remove(String.valueOf(memoryId));
        }
    }

    private void recordCommand(TaskLedger ledger, int step, String rawLine, String result, boolean error) {
        int exitCode = exitCode(result).orElse(error ? 1 : 0);
        String failingLine = exitCode == 0 ? "" : field(failingLine(result));
        ledger.command(new TaskLedger.Command(field(rawLine), exitCode, failingLine, step));
        List<String> segments = segments(rawLine);
        verificationKind(segments).ifPresent(kind -> ledger.verification(
                new TaskLedger.Verification(kind, exitCode == 0, failingLine, step)));
        if (exitCode == 0 && segments.stream().anyMatch(segment -> CREATE_COMMANDS.stream()
                .anyMatch(create -> startsWithCommand(segment, create)))) {
            Matcher url = CREATED_URL.matcher(result == null ? "" : result);
            while (url.find()) {
                ledger.created(field(url.group()));
            }
        }
    }

    private Optional<String> verificationKind(List<String> segments) {
        for (String segment : segments) {
            for (String prefix : settings.verificationCommands()) {
                if (startsWithCommand(segment, prefix)) {
                    return Optional.of(prefix);
                }
            }
        }
        return Optional.empty();
    }

    private static boolean startsWithCommand(String segment, String prefix) {
        return segment.equals(prefix) || segment.startsWith(prefix + " ");
    }

    private static List<String> segments(String line) {
        List<String> segments = new ArrayList<>();
        for (String part : SEPARATOR.split(line)) {
            String segment = ENV_PREFIX.matcher(part.strip()).replaceFirst("").strip();
            if (!segment.isEmpty()) {
                segments.add(segment);
            }
        }
        return segments;
    }

    private static String commandLine(String tool, JsonNode arguments) {
        Optional<String> command = text(arguments, "command");
        if (command.isPresent()) {
            return command.get().strip();
        }
        String values = arguments.valueStream().filter(JsonNode::isValueNode).map(JsonNode::asString)
                .filter(value -> !value.isBlank()).collect(Collectors.joining(" "));
        return values.isEmpty() ? tool : tool + " " + values;
    }

    private static Optional<Integer> exitCode(String result) {
        Matcher matcher = EXIT_CODE.matcher(result == null ? "" : result);
        return matcher.find() ? Optional.of(Integer.parseInt(matcher.group(1))) : Optional.empty();
    }

    private static String failingLine(String result) {
        String fallback = "";
        for (String line : (result == null ? "" : result).split("\\R")) {
            String candidate = line.strip();
            if (candidate.isEmpty() || NOISE.matcher(candidate).matches()) {
                continue;
            }
            if (FAILURE.matcher(candidate).find()) {
                return candidate;
            }
            if (fallback.isEmpty()) {
                fallback = candidate;
            }
        }
        return fallback;
    }

    private String request(List<ChatMessage> history) {
        for (int i = history.size() - 1; i >= 0; i--) {
            if (history.get(i) instanceof UserMessage user) {
                String text = user.contents().stream().filter(TextContent.class::isInstance)
                        .map(content -> ((TextContent) content).text()).collect(Collectors.joining(" "));
                return field(text.replaceAll("\\s+", " "));
            }
        }
        return "";
    }

    private String field(String text) {
        String redacted = redactor.redact(text == null ? "" : text.strip());
        return redacted.length() <= settings.maxFieldChars() ? redacted
                : redacted.substring(0, Math.max(0, settings.maxFieldChars() - 3)) + "...";
    }

    private static JsonNode arguments(String json) {
        try {
            JsonNode node = JSON.readTree(json == null || json.isBlank() ? "{}" : json);
            return node.isObject() ? node : JSON.createObjectNode();
        } catch (JacksonException e) {
            return JSON.createObjectNode();
        }
    }

    private static Optional<String> text(JsonNode arguments, String name) {
        JsonNode value = arguments.get(name);
        return value != null && value.isString() && !value.asString().isBlank()
                ? Optional.of(value.asString())
                : Optional.empty();
    }
}
