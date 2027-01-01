package dev.omatheusmesmo.qlawkus.messaging.outbox;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.card.CardAction;
import dev.omatheusmesmo.qlawkus.card.CardField;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardProgress;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.CardText;
import dev.omatheusmesmo.qlawkus.card.CardTone;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveMessage.Card;
import dev.omatheusmesmo.qlawkus.messaging.outbox.ProactiveMessage.Text;
import dev.omatheusmesmo.qlawkus.store.AtomicFiles;
import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * One file for each message that waits, in a directory only the agent's user can read. A file is deleted after its message
 * was sent, so a crash in between repeats a message and never loses one. The JSON is written field by field, which needs no
 * reflection in a native image.
 */
class HeldMessageFiles {

    private static final String SUFFIX = ".json";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Path directory;

    HeldMessageFiles(Path directory) {
        this.directory = directory;
    }

    /** Saves the message, and says whether it did. */
    boolean save(HeldMessage held) {
        try {
            if (Files.notExists(directory)) {
                Files.createDirectories(directory);
                if (directory.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                    Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
                }
            }
            AtomicFiles.write(file(held), JSON.writeValueAsString(write(held)));
            return true;
        } catch (IOException | UncheckedIOException e) {
            Log.errorf("A held message could not be saved (%s), so it is lost if the agent stops before it is sent",
                    e.getClass().getSimpleName());
            return false;
        }
    }

    void delete(HeldMessage held) {
        try {
            Files.deleteIfExists(file(held));
        } catch (IOException e) {
            Log.warnf("The file of a held message could not be deleted (%s), so a restart sends the message again",
                    e.getClass().getSimpleName());
        }
    }

    /** Everything that waits, the oldest first. A file that cannot be read is set aside. */
    List<HeldMessage> load() {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        List<HeldMessage> found = new ArrayList<>();
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : files.filter(path -> path.toString().endsWith(SUFFIX)).sorted().toList()) {
                read(file).ifPresent(found::add);
            }
        } catch (IOException | UncheckedIOException e) {
            Log.errorf("The held messages in %s cannot be listed: %s", directory, e.getClass().getSimpleName());
        }
        return found;
    }

    private Path file(HeldMessage held) {
        return directory.resolve(held.id() + SUFFIX);
    }

    private Optional<HeldMessage> read(Path file) {
        String name = file.getFileName().toString();
        try {
            return Optional.of(read(name.substring(0, name.length() - SUFFIX.length()),
                    JSON.readTree(Files.readString(file))));
        } catch (IOException | RuntimeException e) {
            Log.warnf("The held message %s cannot be read (%s) and is set aside", file, e.getClass().getSimpleName());
            try {
                Files.move(file, file.resolveSibling(name + ".bad"), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException moving) {
                Log.warnf("The held message %s could not be set aside: %s", file, moving.getClass().getSimpleName());
            }
            return Optional.empty();
        }
    }

    private static ObjectNode write(HeldMessage held) {
        ProactiveMessage message = held.message();
        ObjectNode root = JSON.createObjectNode().put("heldAt", held.heldAt().toString())
                .put("reason", held.reason().name()).put("origin", message.origin().name())
                .put("provider", message.providerId()).put("chat", message.chatId());
        putPresent(root, "thread", message.threadId());
        putPresent(root, "task", message.taskId());
        putPresent(root, "run", message.runId() == null ? null : message.runId().toString());
        switch (message.content()) {
            case Text(String text) -> root.put("text", text);
            case Card(MessageCard card) -> write(card, root.putObject("card"));
        }
        return root;
    }

    private static HeldMessage read(String id, JsonNode root) {
        JsonNode card = root.get("card");
        String run = text(root, "run");
        return new HeldMessage(id, Instant.parse(root.required("heldAt").stringValue()),
                HoldReason.valueOf(root.required("reason").stringValue()),
                new ProactiveMessage(MessageOrigin.valueOf(root.required("origin").stringValue()),
                        root.required("provider").stringValue(), root.required("chat").stringValue(), text(root, "thread"),
                        card == null ? new Text(root.required("text").stringValue()) : new Card(readCard(card)),
                        text(root, "task"), run == null ? null : UUID.fromString(run)));
    }

    private static void write(MessageCard card, ObjectNode node) {
        node.put("kind", card.kind().name()).put("state", card.state().name()).put("title", card.title())
                .put("language", card.language());
        card.footer().ifPresent(footer -> node.put("footer", footer));
        card.progress().ifPresent(steps -> node.putObject("progress").put("done", steps.done()).put("total", steps.total()));
        var lines = node.putArray("lines");
        card.lines().forEach(line -> write(line, lines.addObject()));
        var fields = node.putArray("fields");
        for (CardField field : card.fields()) {
            ObjectNode entry = fields.addObject().put("label", field.label());
            field.mark().ifPresent(mark -> entry.put("mark", mark.name()));
            write(field.value(), entry);
        }
        var actions = node.putArray("actions");
        card.actions().forEach(action -> actions.addObject().put("label", action.label()).put("payload", action.payload())
                .put("command", action.command()).put("tone", action.tone().name()));
    }

    private static MessageCard readCard(JsonNode node) {
        List<CardText> lines = new ArrayList<>();
        node.path("lines").forEach(line -> lines.add(readText(line)));
        List<CardField> fields = new ArrayList<>();
        node.path("fields").forEach(field -> fields.add(new CardField(field.required("label").stringValue(),
                readText(field), Optional.ofNullable(text(field, "mark")).map(CardState::valueOf))));
        List<CardAction> actions = new ArrayList<>();
        node.path("actions").forEach(action -> actions.add(new CardAction(action.required("label").stringValue(),
                action.required("payload").stringValue(), action.required("command").stringValue(),
                CardTone.valueOf(action.required("tone").stringValue()))));
        Optional<CardProgress> progress = Optional.ofNullable(node.get("progress"))
                .map(steps -> new CardProgress(steps.required("done").intValue(), steps.required("total").intValue()));
        return new MessageCard(CardKind.valueOf(node.required("kind").stringValue()),
                CardState.valueOf(node.required("state").stringValue()), node.required("title").stringValue(), lines, fields,
                progress, actions, Optional.ofNullable(text(node, "footer")), node.required("language").stringValue());
    }

    /** Whether the code wrote the text is kept, because every renderer escapes the text it did not write. */
    private static void write(CardText text, ObjectNode node) {
        node.put("value", text.value()).put("untrusted", text instanceof UntrustedText);
    }

    private static CardText readText(JsonNode node) {
        String value = node.required("value").stringValue();
        return node.path("untrusted").asBoolean(true) ? new UntrustedText(value) : new OwnedText(value);
    }

    private static void putPresent(ObjectNode node, String name, String value) {
        if (value != null) {
            node.put(name, value);
        }
    }

    private static String text(JsonNode node, String name) {
        JsonNode value = node.get(name);
        return value == null || value.isNull() ? null : value.stringValue();
    }
}
