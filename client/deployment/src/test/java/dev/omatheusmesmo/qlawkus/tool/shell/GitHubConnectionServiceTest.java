package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.microprofile.config.Config;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import dev.omatheusmesmo.qlawkus.config.SecretsConfig;
import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import dev.omatheusmesmo.qlawkus.permission.PermissionAuditEntry;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Actor;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Outcome;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Status;
import dev.omatheusmesmo.qlawkus.secrets.KeystoreSecretWriter;
import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfigBuilder;

/** Connecting, changing and ending the GitHub connection of a running agent, over a real keystore and broker. */
@DisabledOnOs(OS.WINDOWS)
class GitHubConnectionServiceTest {

    private static final Actor OWNER = Actor.admin("admin-api:owner");

    private static final Instant NOW = Instant.parse("2026-12-29T12:00:00Z");

    private static final String FORMER_TOKEN = "qlawkus.shell.secret-env.\"gh_token\"";

    @TempDir
    Path directory;

    private final Map<String, GitHubIdentity> accounts = Map.of(
            "first-example-token", new GitHubIdentity("octocat", 583231L, null, null),
            "second-example-token", new GitHubIdentity("hubot", 42L, "Hubot", "hubot@example.test"));

    private KeystoreSecretWriter keystore;

    private Agent agent;

    /** One start of the agent, which sees the keystore as it was at that moment. */
    private final class Agent {

        private final RunAsLauncher launcher;

        private final GitHubConnection connection;

        private final ChildEnvironment environment;

        private final SecretRedactor redactor;

        private final GitHubCommandBroker broker;

        private final GitHubIdentityLookup lookup = mock(GitHubIdentityLookup.class);

        private final GitHubConnectionService service;

        private Agent(RunAsLauncher launcher, Map<String, Optional<String>> secretEnv) {
            this.launcher = launcher;
            ShellConfig shell = mock(ShellConfig.class);
            when(shell.secretEnv()).thenReturn(secretEnv);
            when(shell.gitName()).thenReturn(Optional.empty());
            when(shell.gitEmail()).thenReturn(Optional.empty());
            connection = new GitHubConnection(shell, keystore, snapshot());
            environment = new ChildEnvironment(shell, null, launcher, connection);
            redactor = new SecretRedactor(environment);
            broker = new GitHubCommandBroker(environment, null, null, launcher, connection, null, redactor);
            accounts.forEach((token, account) -> doReturn(Optional.of(account)).when(lookup).lookup(token));
            clearInvocations(lookup);
            service = new GitHubConnectionService(connection, lookup, launcher, broker, directory.resolve("github"), 10,
                    Clock.fixed(NOW, ZoneOffset.UTC));
        }

        private Optional<String> tokenOfTheBroker() {
            return Optional.ofNullable(environment.configuredSecrets().get(ChildEnvironment.GH_TOKEN));
        }

        private Optional<String> login() {
            return connection.current().flatMap(GitHubConnection.Connection::login);
        }
    }

    @BeforeEach
    void startAnAgentWithoutAConnection() throws IOException {
        SecretsConfig config = mock(SecretsConfig.class);
        when(config.keystorePath()).thenReturn(directory.resolve("secrets.p12").toString());
        when(config.keystorePassword()).thenReturn(Optional.of("fixture-store-password"));
        keystore = new KeystoreSecretWriter(config);
        assumeTrue(Files.isExecutable(Path.of("/usr/bin/gh")) && Files.isExecutable(Path.of("/usr/bin/git")),
                "the broker needs gh and git");
        agent = start(Map.of());
    }

    @AfterEach
    void removeFiles() {
        if (agent != null) {
            agent.broker.cleanup();
        }
    }

    private Agent start(Map<String, Optional<String>> secretEnv) throws IOException {
        return new Agent(RunAsShellFixture.launcher(FakeSudo.warning(directory), "/usr/bin:/bin"), secretEnv);
    }

    private Agent restart(Map<String, Optional<String>> secretEnv) throws IOException {
        agent.broker.cleanup();
        agent = start(secretEnv);
        return agent;
    }

    private Config snapshot() {
        Map<String, String> stored = keystore.readSecret(GitHubConnection.ALIAS)
                .map(value -> Map.of(GitHubConnection.ALIAS, value)).orElse(Map.of());
        return new SmallRyeConfigBuilder().withSources(new PropertiesConfigSource(stored, "keystore", 350)).build();
    }

    @Test
    void aTokenGitHubRefusesChangesNothing() {
        Outcome outcome = agent.service.connect("unknown-example-token", null, null, OWNER);

        assertEquals(Status.REJECTED, outcome.status());
        assertFalse(outcome.message().contains("unknown-example-token"), outcome.message());
        assertEquals(List.of(), keystore.aliases());
        assertEquals(List.of(), agent.service.audit());
        assertEquals(Optional.empty(), agent.connection.current());
        assertFalse(agent.launcher.environment().containsKey("QLAWKUS_GITHUB_BROKER_URL"));
    }

    @Test
    void aConnectionHoldsAtOnceAndAfterARestart() throws IOException {
        Outcome outcome = agent.service.connect(" first-example-token ", " ", null, OWNER);

        assertEquals(Status.APPLIED, outcome.status(), outcome.message());
        Map<String, String> commands = agent.launcher.environment();
        assertTrue(commands.containsKey("QLAWKUS_GITHUB_BROKER_URL"), commands.toString());
        assertEquals("octocat", commands.get("GIT_AUTHOR_NAME"));
        assertEquals("583231+octocat@users.noreply.github.com", commands.get("GIT_COMMITTER_EMAIL"));
        assertFalse(commands.toString().contains("first-example-token"));
        assertEquals(Optional.of("first-example-token"), agent.tokenOfTheBroker());

        restart(Map.of());

        assertEquals(Optional.of("first-example-token"), agent.tokenOfTheBroker());
        assertEquals(Optional.of("octocat"), agent.login());
        assertEquals(Optional.of("octocat"), agent.connection.current().flatMap(GitHubConnection.Connection::gitName));
    }

    @Test
    void anotherTokenTakesOverWithoutBreakingOpenTerminals() {
        agent.service.connect("first-example-token", null, null, OWNER);
        String capability = agent.broker.brokerCapability;

        assertEquals(Status.APPLIED, agent.service.connect("second-example-token", null, "me@example.test", OWNER).status());

        assertEquals(capability, agent.broker.brokerCapability);
        assertEquals(Optional.of("second-example-token"), agent.tokenOfTheBroker());
        assertEquals("Hubot", agent.launcher.environment().get("GIT_AUTHOR_NAME"));
        assertEquals("me@example.test", agent.launcher.environment().get("GIT_AUTHOR_EMAIL"));
        assertEquals("[redacted] then [redacted]",
                agent.redactor.redact("first-example-token then second-example-token"));
    }

    @Test
    void anEndedConnectionLeavesNothingForCommandsOrTheNextStart() throws IOException {
        agent.service.connect("first-example-token", null, null, OWNER);

        assertEquals(Status.APPLIED, agent.service.disconnect(OWNER).status());

        assertEquals(List.of(), keystore.aliases());
        assertEquals("The GitHub connection is not available", agent.broker.git(new byte[0]).stderr().strip());
        Map<String, String> commands = agent.launcher.environment();
        assertFalse(commands.containsKey("QLAWKUS_GITHUB_BROKER_URL"), commands.toString());
        assertFalse(commands.containsKey("GIT_AUTHOR_NAME"), commands.toString());
        assertEquals("[redacted]", agent.redactor.redact("first-example-token"));
        assertEquals(Optional.empty(), restart(Map.of()).tokenOfTheBroker());
    }

    @Test
    void theOwnerCanConnectAgainAfterEndingTheConnection() {
        agent.service.connect("first-example-token", null, null, OWNER);
        agent.service.disconnect(OWNER);

        assertEquals(Status.APPLIED, agent.service.connect("second-example-token", null, null, OWNER).status());

        assertTrue(agent.launcher.environment().containsKey("QLAWKUS_GITHUB_BROKER_URL"));
        assertEquals("Hubot", agent.launcher.environment().get("GIT_AUTHOR_NAME"));
    }

    @Test
    void everyChangeIsRecordedWithTheAccountAndNeverTheToken() throws IOException {
        agent.service.connect("first-example-token", null, null, OWNER);
        agent.service.connect("second-example-token", null, null, OWNER);
        agent.service.disconnect(OWNER);

        assertEquals(List.of(
                new PermissionAuditEntry(NOW, "admin-api:owner", "rest", "github owner", "@hubot", "none", null, null),
                new PermissionAuditEntry(NOW, "admin-api:owner", "rest", "github owner", "@octocat", "@hubot", null, null),
                new PermissionAuditEntry(NOW, "admin-api:owner", "rest", "github owner", "none", "@octocat", null, null)),
                agent.service.audit());
        assertFalse(Files.readString(directory.resolve("github/audit.json")).contains("example-token"));
    }

    @Test
    void aTokenTheWizardStoredBeforeKeepsWorkingUntilTheOwnerReplacesIt() throws IOException {
        keystore.setSecret(FORMER_TOKEN, "former-example-token");
        restart(Map.of("gh_token", Optional.of("former-example-token")));
        assertEquals(Optional.of("former-example-token"), agent.tokenOfTheBroker());
        assertEquals(Optional.empty(), agent.login());

        agent.service.connect("first-example-token", null, null, OWNER);
        assertEquals(List.of(GitHubConnection.ALIAS), keystore.aliases());
        assertEquals("[redacted]", agent.redactor.redact("former-example-token"));

        agent.service.disconnect(OWNER);
        assertEquals(Optional.empty(), agent.tokenOfTheBroker());
    }

    @Test
    void aTokenTheWizardStoredBeforeCanBeRemoved() throws IOException {
        keystore.setSecret(FORMER_TOKEN, "former-example-token");
        restart(Map.of("gh_token", Optional.of("former-example-token")));

        assertEquals(Status.APPLIED, agent.service.disconnect(OWNER).status());

        assertEquals(List.of(), keystore.aliases());
        assertEquals(Optional.empty(), agent.tokenOfTheBroker());
    }

    @Test
    void aTokenOfTheDeploymentCannotBeRemovedHere() throws IOException {
        restart(Map.of("GH_TOKEN", Optional.of("deployed-example-token")));

        Outcome alone = agent.service.disconnect(OWNER);
        assertEquals(Status.REJECTED, alone.status());
        assertEquals(Optional.of("deployed-example-token"), agent.tokenOfTheBroker());

        agent.service.connect("first-example-token", null, null, OWNER);
        assertEquals(Optional.of("first-example-token"), agent.tokenOfTheBroker());
        Outcome above = agent.service.disconnect(OWNER);
        assertEquals(Status.APPLIED, above.status());
        assertTrue(above.message().contains("deployment"), above.message());
        assertEquals(Optional.of("deployed-example-token"), agent.tokenOfTheBroker());
        assertTrue(agent.launcher.environment().containsKey("QLAWKUS_GITHUB_BROKER_URL"));
    }

    @Test
    void whenCommandsCannotRunNothingIsStored() throws IOException {
        Agent broken = new Agent(RunAsShellFixture.launcher(FakeSudo.refusing(directory, directory.resolve("sudo.log"),
                "sudo: a password is required"), "/usr/bin:/bin"), Map.of());

        assertEquals(Status.REJECTED, broken.service.connect("first-example-token", null, null, OWNER).status());

        assertEquals(List.of(), keystore.aliases());
        assertEquals(Optional.empty(), broken.connection.current());
        assertEquals(List.of(), broken.service.audit());
    }

    @Test
    void whenTheKeystoreCannotBeWrittenTheOldConnectionStays() throws IOException {
        Path file = directory.resolve("secrets.p12");
        Files.writeString(file, "not a keystore");

        assertEquals(Status.REJECTED, agent.service.connect("first-example-token", null, null, OWNER).status());
        assertFalse(agent.launcher.environment().containsKey("QLAWKUS_GITHUB_BROKER_URL"));

        Files.delete(file);
        agent.service.connect("first-example-token", null, null, OWNER);
        Files.writeString(file, "not a keystore");
        assertEquals(Status.REJECTED, agent.service.connect("second-example-token", null, null, OWNER).status());
        assertEquals(Status.REJECTED, agent.service.disconnect(OWNER).status());

        assertEquals(Optional.of("first-example-token"), agent.tokenOfTheBroker());
        assertEquals("octocat", agent.launcher.environment().get("GIT_AUTHOR_NAME"));
        assertEquals(1, agent.service.audit().size());
    }

    @Test
    void aConnectionWhoseSecretIsGoneAlreadyCanStillBeEnded() {
        agent.service.connect("first-example-token", null, null, OWNER);
        keystore.deleteSecret(GitHubConnection.ALIAS);

        assertEquals(Status.APPLIED, agent.service.disconnect(OWNER).status());

        assertEquals(Optional.empty(), agent.tokenOfTheBroker());
    }

    @Test
    void withoutAConnectionThereIsNothingToEnd() {
        assertEquals(Status.UNCHANGED, agent.service.disconnect(OWNER).status());
        assertEquals(List.of(), agent.service.audit());
    }

    @Test
    void withoutRunAsATokenIsRefused() {
        Agent sameUser = new Agent(RunAsLauncher.disabled(), Map.of());

        Outcome outcome = sameUser.service.connect("first-example-token", null, null, OWNER);

        assertEquals(Status.REJECTED, outcome.status());
        assertTrue(outcome.message().contains("qlawkus.shell.run-as"), outcome.message());
        verifyNoInteractions(sameUser.lookup);
        assertEquals(List.of(), keystore.aliases());
    }

    @Test
    void anAuthorWithALineBreakIsRefused() {
        assertEquals(Status.REJECTED,
                agent.service.connect("first-example-token", "Octo\nCat", null, OWNER).status());
        assertEquals(List.of(), keystore.aliases());
    }

    @Test
    void aConnectionMadeDuringTheStartWaitsForItInsteadOfBlockingIt() throws Exception {
        agent.launcher.prepareInBackground(() -> {
            try {
                Thread.sleep(200);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            agent.broker.prepare();
        });

        assertEquals(Status.APPLIED, agent.service.connect("first-example-token", null, null, OWNER).status());
    }
}
