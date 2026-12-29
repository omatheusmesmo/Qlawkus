package dev.omatheusmesmo.qlawkus.tool.shell;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.permission.PermissionAuditEntry;
import dev.omatheusmesmo.qlawkus.permission.PermissionAuditLog;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Actor;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Outcome;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Status;
import dev.omatheusmesmo.qlawkus.permission.PermissionsConfig;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubConnection.Connection;
import io.quarkus.logging.Log;

/**
 * Connects GitHub, changes the token and ends the connection, each at once and only for a surface of the owner: no tool
 * reaches it. Every change is recorded with the account and never the token.
 */
@ApplicationScoped
public class GitHubConnectionService {

    private static final String DIRECTORY_NAME = "github";

    private static final String TARGET = "github owner";

    private static final String NONE = "none";

    private final GitHubConnection connection;

    private final GitHubIdentityLookup accounts;

    private final RunAsLauncher runAs;

    private final GitHubCommandBroker broker;

    private final PermissionAuditLog audit;

    private final Clock clock;

    @Inject
    public GitHubConnectionService(GitHubConnection connection, GitHubIdentityLookup accounts, RunAsLauncher runAs,
            GitHubCommandBroker broker, AgentConfig agent, PermissionsConfig permissions) {
        this(connection, accounts, runAs, broker, Path.of(agent.state().root(), DIRECTORY_NAME),
                permissions.auditRetention(), Clock.systemUTC());
    }

    GitHubConnectionService(GitHubConnection connection, GitHubIdentityLookup accounts, RunAsLauncher runAs,
            GitHubCommandBroker broker, Path directory, int auditRetention, Clock clock) {
        this.connection = connection;
        this.accounts = accounts;
        this.runAs = runAs;
        this.broker = broker;
        this.audit = new PermissionAuditLog(directory, auditRetention);
        this.clock = clock;
    }

    /** Every change, newest first. */
    public List<PermissionAuditEntry> audit() {
        return audit.list();
    }

    /**
     * Uses {@code token} from now on, in place of the one in use. Nothing changes when GitHub refuses it.
     *
     * @param gitName the author of commits, or blank for the name of the account
     * @param gitEmail the email of commits, or blank for the public or private address of the account
     */
    public Outcome connect(String token, String gitName, String gitEmail, Actor owner) {
        if (!runAs.enabled()) {
            return rejected("Enable qlawkus.shell.run-as before saving a GitHub token. "
                    + "This keeps the token out of the agent's shell.");
        }
        if (token == null || token.isBlank()) {
            return rejected("A GitHub token is required.");
        }
        String submitted = token.strip();
        return account(submitted).map(account -> {
            String name = choose(gitName, account.name(), account.login());
            String email = choose(gitEmail, account.email(),
                    account.id() + "+" + account.login() + "@users.noreply.github.com");
            if (hasLineBreak(name) || hasLineBreak(email)) {
                return rejected("The Git author name and email must not contain line breaks.");
            }
            return use(new Connection(submitted, Optional.of(account.login()), Optional.of(name), Optional.of(email)),
                    owner);
        }).orElseGet(() -> rejected("GitHub rejected the token or could not be reached. Nothing was saved."));
    }

    /** Ends the connection. A request to GitHub that already runs finishes with the token it started with. */
    public synchronized Outcome disconnect(Actor owner) {
        String before = describe();
        boolean removed;
        try {
            removed = connection.remove();
        } catch (RuntimeException failure) {
            Log.warnf("The GitHub connection could not be removed from the keystore: %s", failure.getMessage());
            return rejected("The keystore could not be changed. GitHub is still connected.");
        }
        boolean deployed = connection.current().isPresent();
        if (!removed) {
            return deployed
                    ? rejected("The deployment sets this token. Remove it there and restart the agent.")
                    : new Outcome(Status.UNCHANGED, "GitHub is not connected.", null);
        }
        if (deployed) {
            broker.attach();
        } else {
            broker.detach();
        }
        record(before, owner);
        return new Outcome(Status.APPLIED, deployed
                ? "Your GitHub connection is gone. The token the deployment sets is in use now."
                : "GitHub is disconnected. The token stays valid until you revoke it on GitHub.", null);
    }

    private synchronized Outcome use(Connection next, Actor owner) {
        Optional<String> problem = prepareBroker();
        if (problem.isPresent()) {
            return rejected(problem.get() + ". Nothing was saved.");
        }
        String before = describe();
        try {
            connection.replace(next);
        } catch (RuntimeException failure) {
            if (connection.current().isEmpty()) {
                broker.detach();
            }
            Log.warnf("The GitHub connection could not be stored: %s", failure.getMessage());
            return rejected("Could not save the GitHub connection.");
        }
        broker.attach();
        record(before, owner);
        return new Outcome(Status.APPLIED, "Connected as " + describe() + ". Commits will be authored as "
                + next.gitName().orElseThrow() + " <" + next.gitEmail().orElseThrow() + ">.", null);
    }

    /** The checks of the start prepare the broker too, so they finish first: each would wait for the other. */
    private Optional<String> prepareBroker() {
        try {
            runAs.awaitPreparation();
        } catch (RuntimeException failure) {
            return Optional.of("Commands cannot run: " + failure.getMessage());
        }
        return broker.prepare();
    }

    private Optional<GitHubIdentity> account(String token) {
        try {
            return accounts.lookup(token).filter(account -> !account.login().isBlank() && account.id() != null);
        } catch (RuntimeException failure) {
            return Optional.empty();
        }
    }

    private void record(String before, Actor owner) {
        String after = describe();
        Log.infof("GitHub connection change by %s via %s: %s -> %s", owner.name(), owner.channel(), before, after);
        try {
            audit.append(new PermissionAuditEntry(clock.instant(), owner.name(), owner.channel(), TARGET, before, after,
                    null, null));
        } catch (RuntimeException failure) {
            Log.error("The GitHub connection was changed but the change could not be written to the audit log", failure);
        }
    }

    private String describe() {
        return connection.current().map(current -> current.login().map(login -> "@" + login).orElse("configured token"))
                .orElse(NONE);
    }

    private static Outcome rejected(String message) {
        return new Outcome(Status.REJECTED, message, null);
    }

    private static String choose(String override, String ofAccount, String fallback) {
        if (override != null && !override.isBlank()) {
            return override.strip();
        }
        return ofAccount == null || ofAccount.isBlank() ? fallback : ofAccount.strip();
    }

    private static boolean hasLineBreak(String value) {
        return value.chars().anyMatch(Character::isISOControl);
    }
}
