package dev.omatheusmesmo.qlawkus.tool.shell;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.eclipse.microprofile.config.Config;

import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import dev.omatheusmesmo.qlawkus.secrets.KeystoreSecretWriter;
import io.quarkus.logging.Log;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The GitHub account commands work with, as it is now and not as it was at the start. The owner's own connection is one
 * keystore entry, so it is replaced as a whole. Below it stands a token configured as
 * {@code qlawkus.shell.secret-env."GH_TOKEN"}, by the deployment or by a release that stored it that way.
 */
@ApplicationScoped
public class GitHubConnection {

    /** The keystore entry of the owner's connection. The last part names who it belongs to. */
    static final String ALIAS = "qlawkus.github.owner";

    private static final String FORMER_TOKEN = "qlawkus.shell.secret-env.\"gh_token\"";

    private static final Set<String> FORMER_ALIASES = Set.of(FORMER_TOKEN, "qlawkus.shell.git-name",
            "qlawkus.shell.git-email");

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ShellConfig shell;

    private final KeystoreSecretWriter keystore;

    private final Config config;

    private volatile State state;

    /**
     * @param login the account, or empty when the token came from the configuration, which does not name it
     */
    public record Connection(String token, Optional<String> login, Optional<String> gitName, Optional<String> gitEmail) {

        /** Leaves the token out. */
        @Override
        public String toString() {
            return "Connection[login=" + login + "]";
        }
    }

    /**
     * @param former the tokens in use before, which a command started earlier can still print
     */
    private record State(Optional<Connection> stored, Optional<Connection> configured, Set<String> former) {

        private Optional<Connection> current() {
            return stored.or(() -> configured);
        }

        private State next(Optional<Connection> nextStored, Optional<Connection> nextConfigured) {
            Set<String> tokens = Stream.concat(former.stream(), Stream.of(stored, configured).flatMap(Optional::stream)
                    .map(Connection::token)).collect(Collectors.toUnmodifiableSet());
            return new State(nextStored, nextConfigured, tokens);
        }
    }

    @Inject
    public GitHubConnection(ShellConfig shell, KeystoreSecretWriter keystore, Config config) {
        this.shell = shell;
        this.keystore = keystore;
        this.config = config;
    }

    /** The connection in use, or empty when there is none. */
    public Optional<Connection> current() {
        return state().current();
    }

    /** Whether the connection in use is the owner's own and not one from the configuration. */
    public boolean ownedByOwner() {
        return state().stored().isPresent();
    }

    Set<String> formerTokens() {
        return state().former();
    }

    /** Stores {@code next} and uses it from now on. Entries of the former format go, so they cannot come back. */
    synchronized void replace(Connection next) {
        State before = state();
        keystore.setSecret(ALIAS, write(next));
        boolean replaced = deleteFormerEntries();
        state = before.next(Optional.of(next), replaced ? Optional.empty() : before.configured());
    }

    /**
     * Ends the owner's connection, also when its keystore entry is gone already.
     *
     * @return whether there was one. A token the deployment configures stays in use.
     */
    synchronized boolean remove() {
        State before = state();
        keystore.deleteSecret(ALIAS);
        boolean owned = before.stored().isPresent();
        boolean former = deleteFormerEntries();
        if (owned || former) {
            state = before.next(Optional.empty(), former ? Optional.empty() : before.configured());
        }
        return owned || former;
    }

    private boolean deleteFormerEntries() {
        List<String> found = keystore.aliases().stream().filter(FORMER_ALIASES::contains).toList();
        found.forEach(keystore::deleteSecret);
        return found.contains(FORMER_TOKEN);
    }

    private State state() {
        State loaded = state;
        return loaded == null ? load() : loaded;
    }

    private synchronized State load() {
        if (state == null) {
            state = new State(stored(), configured(), Set.of());
        }
        return state;
    }

    /** Reads the snapshot of the start, which opened the keystore already. The raw value skips {@code ${...}} expansion. */
    private Optional<Connection> stored() {
        return Optional.ofNullable(config.getConfigValue(ALIAS).getRawValue()).flatMap(GitHubConnection::read);
    }

    private Optional<Connection> configured() {
        return Optional.ofNullable(ChildEnvironment.secretEnv(shell).get(ChildEnvironment.GH_TOKEN))
                .filter(token -> !token.isBlank())
                .map(token -> new Connection(token, Optional.empty(), shell.gitName(), shell.gitEmail()));
    }

    private static String write(Connection connection) {
        ObjectNode node = JSON.createObjectNode().put("token", connection.token());
        connection.login().ifPresent(login -> node.put("login", login));
        connection.gitName().ifPresent(name -> node.put("gitName", name));
        connection.gitEmail().ifPresent(email -> node.put("gitEmail", email));
        return JSON.writeValueAsString(node);
    }

    private static Optional<Connection> read(String stored) {
        try {
            JsonNode node = JSON.readTree(stored);
            return text(node, "token").map(token -> new Connection(token, text(node, "login"), text(node, "gitName"),
                    text(node, "gitEmail")));
        } catch (JacksonException unreadable) {
            Log.warn("The stored GitHub connection cannot be read and is not used. Connect GitHub again.");
            return Optional.empty();
        }
    }

    private static Optional<String> text(JsonNode node, String field) {
        return Optional.of(node.path(field).asString("")).filter(value -> !value.isBlank());
    }
}
