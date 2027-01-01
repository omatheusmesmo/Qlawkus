package dev.omatheusmesmo.qlawkus.specialists;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import dev.omatheusmesmo.qlawkus.agent.Principals;
import dev.omatheusmesmo.qlawkus.cognition.MemorySlice;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The crew board: one JSON file per crew, replaced atomically. Fields are written and read by name through
 * the tree model, so no reflection is involved and a native image keeps the same layout. Reading never
 * creates the directory.
 */
class CrewStore {

    private static final Pattern ID = Pattern.compile("[0-9a-f]{16}");
    private static final String SUFFIX = ".json";

    private final Path directory;
    private final JsonMapper json = JsonMapper.builder().build();

    CrewStore(Path directory) {
        this.directory = directory;
    }

    static boolean isId(String candidate) {
        return candidate != null && ID.matcher(candidate).matches();
    }

    Optional<Crew> find(String id) {
        if (!isId(id)) {
            return Optional.empty();
        }
        Path file = directory.resolve(id + SUFFIX);
        return Files.isRegularFile(file) ? read(file) : Optional.empty();
    }

    /** Whether a crew was ever kept, told from the file names alone. */
    boolean hasCrews() {
        if (!Files.isDirectory(directory)) {
            return false;
        }
        try (Stream<Path> files = Files.list(directory)) {
            return files.anyMatch(file -> file.getFileName().toString().endsWith(SUFFIX));
        } catch (IOException failure) {
            return true;
        }
    }

    /** Every readable crew, newest first. */
    List<Crew> list() {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(directory)) {
            List<Crew> crews = new ArrayList<>();
            files.filter(file -> file.getFileName().toString().endsWith(SUFFIX))
                    .forEach(file -> read(file).ifPresent(crews::add));
            crews.sort(Comparator.comparing(Crew::createdAt).reversed());
            return crews;
        } catch (IOException failure) {
            Log.warnf("Crew board could not be listed (%s)", failure.getClass().getSimpleName());
            throw unavailable();
        }
    }

    void save(Crew crew) {
        try {
            Files.createDirectories(directory);
            Path temporary = Files.createTempFile(directory, "crew-", ".tmp");
            try {
                Files.write(temporary, json.writeValueAsBytes(toJson(crew)));
                Files.move(temporary, directory.resolve(crew.id() + SUFFIX), StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException | RuntimeException failure) {
            Log.warnf("Crew %s could not be written (%s)", crew.id(), failure.getClass().getSimpleName());
            throw unavailable();
        }
    }

    void delete(String id) {
        try {
            Files.deleteIfExists(directory.resolve(id + SUFFIX));
        } catch (IOException failure) {
            Log.warnf("Crew %s could not be removed (%s)", id, failure.getClass().getSimpleName());
        }
    }

    private Optional<Crew> read(Path file) {
        try {
            JsonNode node = json.readTree(Files.readAllBytes(file));
            String id = text(node, "id");
            if (!isId(id) || !file.getFileName().toString().equals(id + SUFFIX)) {
                throw new IOException("Crew file does not match its id");
            }
            List<CrewWorker> workers = new ArrayList<>();
            for (JsonNode worker : node.path("workers")) {
                workers.add(new CrewWorker(text(worker, "name"), text(worker, "brief"), grant(worker.path("grant")),
                        tier(worker), after(worker.path("after")), worker.path("requiresSuccess").asBoolean(false),
                        WorkerState.valueOf(text(worker, "state")), instant(worker, "queuedAt"),
                        instant(worker, "startedAt"), instant(worker, "finishedAt"), text(worker, "result"),
                        text(worker, "error"), approvals(worker.path("approvals")),
                        worker.path("tokens").asLong(0), questions(worker.path("questions")),
                        notes(worker.path("notes")), worker.path("retries").asInt(0),
                        worker.path("readOutside").asBoolean(false), worktree(worker.path("worktree")),
                        text(worker, "specialist")));
            }
            JsonNode origin = node.path("origin");
            String principal = text(node, "principal");
            return Optional.of(new Crew(id, text(node, "title"), principal == null ? Principals.OWNER : principal,
                    instant(node, "createdAt"),
                    new CrewOrigin(text(origin, "memoryId"), text(origin, "providerId"), text(origin, "chatId"),
                            origin.path("readOutside").asBoolean(false), origin.path("scheduled").asBoolean(false),
                            text(origin, "scheduledTaskId")),
                    node.path("notified").asBoolean(false), workers, node.path("tokens").asLong(0),
                    text(node, "request"), text(node, "summary")));
        } catch (IOException | RuntimeException failure) {
            Log.warnf("Skipping unreadable crew file (%s)", failure.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private ObjectNode toJson(Crew crew) {
        ObjectNode node = json.createObjectNode();
        node.put("id", crew.id());
        node.put("title", crew.title());
        node.put("principal", crew.principal());
        put(node, "createdAt", crew.createdAt());
        node.putObject("origin")
                .put("memoryId", crew.origin().memoryId())
                .put("providerId", crew.origin().providerId())
                .put("chatId", crew.origin().chatId())
                .put("readOutside", crew.origin().readOutside())
                .put("scheduled", crew.origin().scheduled())
                .put("scheduledTaskId", crew.origin().scheduledTaskId());
        node.put("notified", crew.notified());
        node.put("tokens", crew.tokens());
        node.put("request", crew.request());
        node.put("summary", crew.summary());
        var workers = node.putArray("workers");
        for (CrewWorker worker : crew.workers()) {
            ObjectNode entry = workers.addObject();
            entry.put("name", worker.name());
            entry.put("brief", worker.brief());
            ObjectNode grant = entry.putObject("grant");
            grant.put("access", worker.grant().access().name());
            var tools = grant.putArray("tools");
            worker.grant().tools().forEach(tools::add);
            var memory = grant.putArray("memory");
            worker.grant().memory().stream().sorted().map(MemorySlice::word).forEach(memory::add);
            entry.put("model", worker.model().name());
            var after = entry.putArray("after");
            worker.after().forEach(after::add);
            entry.put("requiresSuccess", worker.requiresSuccess());
            entry.put("state", worker.state().name());
            put(entry, "queuedAt", worker.queuedAt());
            put(entry, "startedAt", worker.startedAt());
            put(entry, "finishedAt", worker.finishedAt());
            entry.put("result", worker.result());
            entry.put("error", worker.error());
            entry.put("tokens", worker.tokens());
            entry.put("retries", worker.retries());
            entry.put("readOutside", worker.readOutside());
            if (worker.worktree() != null) {
                entry.putObject("worktree")
                        .put("repository", worker.worktree().repository())
                        .put("path", worker.worktree().path())
                        .put("branch", worker.worktree().branch());
            }
            if (worker.specialist() != null) {
                entry.put("specialist", worker.specialist());
            }
            var approvals = entry.putArray("approvals");
            for (CrewApproval approval : worker.approvals()) {
                ObjectNode decided = approvals.addObject();
                decided.put("id", approval.id());
                decided.put("tool", approval.tool());
                decided.put("status", approval.status());
                decided.put("summary", approval.summary());
                put(decided, "decidedAt", approval.decidedAt());
            }
            var questions = entry.putArray("questions");
            for (CrewQuestion question : worker.questions()) {
                ObjectNode q = questions.addObject();
                q.put("id", question.id());
                q.put("question", question.question());
                var options = q.putArray("options");
                question.options().forEach(options::add);
                q.put("state", question.state().name());
                put(q, "askedAt", question.askedAt());
                put(q, "answeredAt", question.answeredAt());
                q.put("answer", question.answer());
                q.put("actor", question.actor());
                q.put("providerId", question.providerId());
                q.put("chatId", question.chatId());
                q.put("messageId", question.messageId());
            }
            var notes = entry.putArray("notes");
            for (CrewNote note : worker.notes()) {
                ObjectNode n = notes.addObject();
                n.put("id", note.id());
                n.put("text", note.text());
                n.put("status", note.status().name());
                put(n, "createdAt", note.createdAt());
                put(n, "deliveredAt", note.deliveredAt());
                n.put("actor", note.actor());
            }
        }
        return node;
    }

    private static SpecialistsConfig.Tier tier(JsonNode node) {
        String value = text(node, "model");
        if (value != null) {
            try {
                return SpecialistsConfig.Tier.valueOf(value);
            } catch (IllegalArgumentException unknown) {
                return SpecialistsConfig.Tier.DEFAULT;
            }
        }
        return SpecialistsConfig.Tier.DEFAULT;
    }

    private static CrewWorktree worktree(JsonNode node) {
        return node.isObject()
                ? new CrewWorktree(text(node, "repository"), text(node, "path"), text(node, "branch"))
                : null;
    }

    private static List<String> after(JsonNode node) {
        List<String> after = new ArrayList<>();
        for (JsonNode dep : node) {
            if (dep.isString()) {
                after.add(dep.asString());
            }
        }
        return after;
    }

    private static CrewGrant grant(JsonNode node) {
        if (!node.isObject()) {
            return CrewGrant.READ_ONLY;
        }
        List<String> tools = new ArrayList<>();
        node.path("tools").forEach(tool -> tools.add(tool.asString()));
        Set<MemorySlice> memory = new HashSet<>();
        node.path("memory").forEach(slice -> MemorySlice.parse(slice.asString()).ifPresent(memory::add));
        return new CrewGrant(CrewAccess.parse(text(node, "access")), tools, memory);
    }

    private static List<CrewApproval> approvals(JsonNode node) {
        List<CrewApproval> approvals = new ArrayList<>();
        for (JsonNode decided : node) {
            approvals.add(new CrewApproval(text(decided, "id"), text(decided, "tool"), text(decided, "status"),
                    text(decided, "summary"), instant(decided, "decidedAt")));
        }
        return approvals;
    }

    private static List<CrewQuestion> questions(JsonNode node) {
        List<CrewQuestion> questions = new ArrayList<>();
        for (JsonNode item : node) {
            List<String> options = new ArrayList<>();
            item.path("options").forEach(option -> {
                if (option.isString()) {
                    options.add(option.asString());
                }
            });
            String stateText = text(item, "state");
            QuestionState state = stateText == null ? QuestionState.CANCELLED : QuestionState.valueOf(stateText);
            questions.add(new CrewQuestion(text(item, "id"), text(item, "question"), options, state,
                    instant(item, "askedAt"), instant(item, "answeredAt"), text(item, "answer"),
                    text(item, "actor"), text(item, "providerId"), text(item, "chatId"), text(item, "messageId")));
        }
        return questions;
    }

    private static List<CrewNote> notes(JsonNode node) {
        List<CrewNote> notes = new ArrayList<>();
        for (JsonNode item : node) {
            String statusText = text(item, "status");
            NoteStatus status = statusText == null ? NoteStatus.UNDELIVERED : NoteStatus.valueOf(statusText);
            notes.add(new CrewNote(text(item, "id"), text(item, "text"), status,
                    instant(item, "createdAt"), instant(item, "deliveredAt"),
                    text(item, "actor")));
        }
        return notes;
    }

    private static void put(ObjectNode node, String field, Instant value) {
        node.put(field, value == null ? null : value.toString());
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }

    private static Instant instant(JsonNode node, String field) {
        String value = text(node, field);
        return value == null ? null : Instant.parse(value);
    }

    private static SpecialistProblem unavailable() {
        return new SpecialistProblem(503, "The crew board is unavailable.");
    }
}
