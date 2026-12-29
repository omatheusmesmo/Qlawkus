package dev.omatheusmesmo.qlawkus.sandbox.egress;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * What the owner changed in the list of hosts, in {@code hosts.json} under the state root. It goes through the Jackson
 * tree model, so a native image needs no reflection for it, and a write is moved into place whole.
 *
 * <p>
 * An unreadable file stops the start: without it, a host the owner took away would be reachable again.
 */
final class EgressHostsFile {

    static final String DIRECTORY_NAME = "egress";

    static final String FILE_NAME = "hosts.json";

    private static final int VERSION = 1;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final Path directory;

    /** What is different from the configured list. */
    record Changes(Set<String> added, Set<String> removed) {

        static final Changes NONE = new Changes(Set.of(), Set.of());

        Changes {
            added = Collections.unmodifiableSortedSet(new TreeSet<>(added));
            removed = Collections.unmodifiableSortedSet(new TreeSet<>(removed));
        }

        Changes with(String host, Set<String> configured) {
            return configured.contains(host) ? new Changes(added, less(removed, host))
                    : new Changes(more(added, host), removed);
        }

        Changes without(String host, Set<String> configured) {
            return new Changes(less(added, host), configured.contains(host) ? more(removed, host) : removed);
        }

        private static Set<String> more(Set<String> hosts, String host) {
            Set<String> more = new TreeSet<>(hosts);
            more.add(host);
            return more;
        }

        private static Set<String> less(Set<String> hosts, String host) {
            Set<String> less = new TreeSet<>(hosts);
            less.remove(host);
            return less;
        }
    }

    EgressHostsFile(Path directory) {
        this.directory = directory;
    }

    Changes load() {
        Path file = directory.resolve(FILE_NAME);
        if (!Files.isRegularFile(file)) {
            return Changes.NONE;
        }
        try {
            JsonNode root = JSON.readTree(Files.readString(file, StandardCharsets.UTF_8));
            return new Changes(hosts(root.path("added")), hosts(root.path("removed")));
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("The list of hosts at " + file + " cannot be read; fix or remove it to start ("
                    + e.getMessage() + ")", e);
        }
    }

    void save(Changes changes) {
        ObjectNode root = JSON.createObjectNode().put("version", VERSION);
        changes.added().forEach(root.putArray("added")::add);
        changes.removed().forEach(root.putArray("removed")::add);
        Path file = directory.resolve(FILE_NAME);
        Path temp = directory.resolve(FILE_NAME + ".tmp");
        try {
            Files.createDirectories(directory);
            Files.writeString(temp, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot write the list of hosts at " + file, e);
        }
    }

    private static Set<String> hosts(JsonNode array) {
        Set<String> hosts = new TreeSet<>();
        for (JsonNode host : array) {
            if (!EgressAllowlist.isEntry(host.asText())) {
                throw new IllegalArgumentException("'" + host.asText() + "' is not a host");
            }
            hosts.add(EgressAllowlist.normalize(host.asText()));
        }
        return hosts;
    }
}
