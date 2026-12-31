package dev.omatheusmesmo.qlawkus.console.management;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;

import io.quarkus.logging.Log;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What became of the first tasks, in {@code console/first-tasks.json} under the state root. It goes through the Jackson
 * tree model, so it needs no reflection in a native image.
 */
final class FirstTaskFile {

    /** Why the list is no longer shown. */
    enum Closed {
        DISMISSED,
        COMPLETED,
        /** The agent was already in use before it had this list. */
        EXISTING
    }

    /** @param closed null while the list is still shown */
    record State(List<String> done, Closed closed) {

        static final State FRESH = new State(List.of(), null);

        State with(Collection<String> ids) {
            var all = new TreeSet<>(done);
            all.addAll(ids);
            return new State(List.copyOf(all), closed);
        }

        State closedAs(Closed reason) {
            return new State(done, reason);
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final Path file;

    FirstTaskFile(Path file) {
        this.file = file;
    }

    /** Empty when there is no file. One that cannot be read counts as closed: nagging again would be worse. */
    Optional<State> read() {
        if (!Files.isRegularFile(file)) {
            return Optional.empty();
        }
        try {
            JsonNode root = JSON.readTree(Files.readString(file));
            Closed closed = root.path("closed").isString() ? Closed.valueOf(root.path("closed").stringValue()) : null;
            return Optional.of(new State(JsonCatalog.strings(root, "done"), closed));
        } catch (IOException | RuntimeException e) {
            Log.warnf("The first tasks at %s cannot be read (%s), so they are not shown", file, e.getClass().getSimpleName());
            return Optional.of(State.FRESH.closedAs(Closed.DISMISSED));
        }
    }

    void write(State state) {
        ObjectNode root = JSON.createObjectNode();
        var done = root.putArray("done");
        state.done().forEach(done::add);
        if (state.closed() != null) {
            root.put("closed", state.closed().name());
        }
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(temp, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root));
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write the first tasks at " + file, e);
        }
    }
}
