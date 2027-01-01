package dev.omatheusmesmo.qlawkus.tool.worktree;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.card.CardField;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import dev.omatheusmesmo.qlawkus.dto.PullRequestResult;
import dev.omatheusmesmo.qlawkus.guard.OutsideMarks;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.tool.shell.ChildEnvironment;
import dev.omatheusmesmo.qlawkus.tool.shell.ConversationTokens;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubCommandBroker;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubConnection;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceConfinement;
import io.smallrye.config.SmallRyeConfigBuilder;

class PullRequestServiceTest {

    private static final String GITHUB_URL = "https://github.com/owner/sample.git";
    private static final String PR_URL = "https://github.com/owner/sample/pull/42";
    private static final String CONVERSATION = "task-pr-1090";
    private static final String FAKE_TOKEN = "ghp_ExampleFakeTokenForTesting1234567890";

    private static final AgentDeliveryContext.Snapshot ORIGIN = new AgentDeliveryContext.Snapshot(CONVERSATION,
            "discord", "chat-1");

    @TempDir
    Path temp;

    private Path bare;
    private Path workspace;
    private Path repo;
    private Path ghLog;
    private Path gitLog;
    private Path ghChecksJson;
    private Path prCreateCount;
    private Path prStateFile;
    private WorkspaceConfinement confinement;
    private GitWorktrees worktrees;
    private TaskLedgers ledgers;
    private GitHubCommandBroker broker;
    private SecretRedactor redactor;
    private ScheduledExecutorService timers;
    private List<MessageCardReadyEvent> notices;
    private PullRequestService service;

    @BeforeEach
    void setUp() throws Exception {
        bare = Files.createDirectories(temp.resolve("remote.git"));
        git(bare, "init", "--bare", "-b", "main");

        workspace = Files.createDirectories(temp.resolve("workspace")).toRealPath();
        repo = Files.createDirectories(workspace.resolve("sample"));
        git(repo, "init", "-b", "main");
        git(repo, "config", "user.name", "Example Bot");
        git(repo, "config", "user.email", "bot@example.test");
        git(repo, "config", "commit.gpgsign", "false");
        Files.writeString(repo.resolve("README.md"), "hello\n");
        git(repo, "add", "README.md");
        git(repo, "commit", "-m", "chore: initial");
        git(repo, "remote", "add", "origin", bare.toString());
        git(repo, "push", "-u", "origin", "main");
        git(repo, "remote", "set-url", "origin", GITHUB_URL);
        git(repo, "symbolic-ref", "refs/remotes/origin/HEAD", "refs/remotes/origin/main");

        ghLog = temp.resolve("gh.log");
        gitLog = temp.resolve("git.log");
        ghChecksJson = temp.resolve("checks.json");
        prCreateCount = temp.resolve("pr-create.count");
        prStateFile = temp.resolve("pr-state.json");
        Files.writeString(ghLog, "");
        Files.writeString(ghChecksJson, "[]");
        Files.writeString(prCreateCount, "0");

        ShellConfig shellConfig = mock(ShellConfig.class);
        when(shellConfig.envAllowlist()).thenReturn(List.of("PATH", "HOME", "USER", "TMPDIR"));
        when(shellConfig.secretEnv()).thenReturn(Map.of("GH_TOKEN", Optional.of("unit-test-token")));
        when(shellConfig.gitName()).thenReturn(Optional.of("Example Bot"));
        when(shellConfig.gitEmail()).thenReturn(Optional.of("bot@example.test"));

        RunAsLauncher disabledRunAs = RunAsLauncher.disabled();
        confinement = new WorkspaceConfinement(null, disabledRunAs);
        setField(confinement, "workspaceRoot", workspace.toString());
        setField(confinement, "restrictToWorkspace", true);

        ChildEnvironment localEnv = new ChildEnvironment(shellConfig, confinement, disabledRunAs,
                new GitHubConnection(shellConfig, null, new SmallRyeConfigBuilder().build()));
        redactor = new SecretRedactor(localEnv);

        worktrees = new GitWorktrees(confinement, disabledRunAs, localEnv, redactor, temp.resolve("worktrees.json"));
        ledgers = new TaskLedgers(TaskLedgers.Settings.defaults(), redactor);

        ChildEnvironment brokerEnv = mock(ChildEnvironment.class);
        when(brokerEnv.configuredSecrets()).thenReturn(Map.of("GH_TOKEN", "unit-test-token"));
        RunAsLauncher brokerRunAs = new RunAsLauncher(Optional.of("agentdev"), "qlawkus", "/bin/false",
                Map.of("PATH", "/usr/bin:/bin"), user -> Optional.of("/home/" + user));
        GitHubConnection connection = new GitHubConnection(shellConfig, null, new SmallRyeConfigBuilder().build());
        broker = new GitHubCommandBroker(brokerEnv, ledgers, new ConversationTokens(), brokerRunAs, connection,
                confinement, redactor);
        Path privateDir = Files.createDirectories(temp.resolve("broker-private"));
        setField(broker, "privateConfigDirectory", privateDir);
        setField(broker, "brokerCapability", "a".repeat(43));
        setField(broker, "ghExecutable", writeStubGh().toString());
        setField(broker, "gitExecutable", writeStubGit().toString());

        timers = Executors.newSingleThreadScheduledExecutor();
        notices = new CopyOnWriteArrayList<>();
        OwnerChatDirectory chats = mock(OwnerChatDirectory.class);
        when(chats.mostRecent()).thenReturn(Optional.empty());

        service = new PullRequestService(worktrees, confinement, broker, ledgers, redactor, connection,
                new GitCommand(disabledRunAs, localEnv), chats, notices::add, timers,
                Duration.ofMillis(40), Duration.ofMillis(40), 3);
    }

    @AfterEach
    void tearDown() {
        service.shutdown();
        timers.shutdownNow();
    }

    @Test
    void opensPullRequestOnceAndSecondCallReportsExistingOne() throws Exception {
        Worktree worktree = worktrees.create("sample", "feat/add-greeting");
        Path wtPath = Path.of(worktree.path());
        Files.writeString(wtPath.resolve("greeting.txt"), "hi\n");
        ledgers.record(CONVERSATION,
                ToolExecutionRequest.builder()
                        .name("writeFile")
                        .arguments("{\"path\":\"" + wtPath.resolve("greeting.txt") + "\"}")
                        .build(),
                "ok", false);
        ledgers.record(CONVERSATION,
                ToolExecutionRequest.builder()
                        .name("writeFile")
                        .arguments("{\"path\":\"" + workspace.resolve("elsewhere/private-plan.txt") + "\"}")
                        .build(),
                "ok", false);
        ledgers.record(CONVERSATION,
                ToolExecutionRequest.builder()
                        .name("runCommand")
                        .arguments("{\"command\":\"mvn test\"}")
                        .build(),
                "Exit code: 0\nBUILD SUCCESS\n", false);

        PullRequestResult first = service.openPullRequest(worktree.path(), "feat: add greeting", ORIGIN);

        assertTrue(first.success(), first.message());
        assertFalse(first.existing());
        assertEquals(PR_URL, first.url());
        assertEquals("feat/add-greeting", first.branch());
        assertEquals("1", Files.readString(prCreateCount).strip());
        assertTrue(git(bare, "rev-parse", "refs/heads/feat/add-greeting").matches("[0-9a-f]{40}"));

        String ghInvocation = Files.readString(ghLog);
        assertTrue(ghInvocation.contains("greeting.txt"), ghInvocation);
        assertTrue(ghInvocation.contains("mvn"), ghInvocation);
        assertTrue(ghInvocation.contains("passed"), ghInvocation);
        assertTrue(ghInvocation.contains(GitHubCommandBroker.PULL_REQUEST_FOOTER), ghInvocation);
        assertFalse(ghInvocation.contains("private-plan"), ghInvocation);

        String push = Files.readString(gitLog).lines().filter(line -> line.contains("push ")).findFirst().orElseThrow();
        assertTrue(push.contains("refs/heads/feat/add-greeting:refs/heads/feat/add-greeting"), push);
        assertFalse(push.contains("--force") || push.contains(" -f") || push.contains(" +"), push);

        assertTrue(ledgers.snapshot(CONVERSATION).orElseThrow().created().contains(PR_URL));

        PullRequestResult second = service.openPullRequest(worktree.path(), "feat: add greeting", ORIGIN);

        assertTrue(second.success(), second.message());
        assertTrue(second.existing());
        assertTrue(second.message().contains("Nothing was committed or pushed"), second.message());
        assertEquals(PR_URL, second.url());
        assertEquals("1", Files.readString(prCreateCount).strip());
    }

    @Test
    void refusesDefaultBranch() throws Exception {
        Worktree worktree = worktrees.create("sample", "topic/switch-back");
        Path wtPath = Path.of(worktree.path());
        git(wtPath, "checkout", "--ignore-other-worktrees", "main");
        Files.writeString(wtPath.resolve("bad.txt"), "nope\n");

        PullRequestResult result = service.openPullRequest(worktree.path(), "feat: on main", ORIGIN);

        assertFalse(result.success());
        assertTrue(result.message().toLowerCase().contains("default branch"), result.message());
        assertEquals("0", Files.readString(prCreateCount).strip());
    }

    @Test
    void redCheckIsReportedInOneCardWithTheTokenMasked() throws Exception {
        checks("""
                [
                  {"name": "build with %s", "state": "FAILURE", "bucket": "fail"},
                  {"name": "lint", "state": "SUCCESS", "bucket": "pass"},
                  {"name": "slow", "state": "IN_PROGRESS", "bucket": "pending"}
                ]
                """.formatted(FAKE_TOKEN));

        MessageCardReadyEvent event = watchedCard();

        assertEquals("discord", event.providerId());
        assertEquals("chat-1", event.chatId());
        assertEquals(CardState.FAILED, event.card().state());
        assertTrue(lines(event).contains("1 of 3 checks failed, and some are still running."), lines(event));

        List<CardField> fields = event.card().fields();
        assertEquals(1, fields.size());
        UntrustedText job = assertInstanceOf(UntrustedText.class, fields.getFirst().value());
        assertEquals("build with " + SecretRedactor.MASK, job.value());
    }

    @Test
    void checksThatOutliveTheWatchAreReportedAsStillRunning() throws Exception {
        checks("""
                [{"name": "slow", "state": "IN_PROGRESS", "bucket": "pending"}]
                """);

        MessageCardReadyEvent event = watchedCard();

        assertEquals(CardState.WORKING, event.card().state());
        assertEquals(3, looks());
        assertTrue(lines(event).contains("I stopped watching them."), lines(event));
    }

    @Test
    void repositoryWithoutChecksEndsTheWatchQuietly() throws Exception {
        service.watchChecks(PR_URL, ORIGIN);

        await(() -> looks() == 3);
        timers.schedule(() -> {
        }, 200, TimeUnit.MILLISECONDS).get();
        assertEquals(3, looks());
        assertTrue(notices.isEmpty());
    }

    @Test
    void modelIsToldTheCountsAndOnlyTheNamesThatDidNotPass() throws Exception {
        checks("""
                [
                  {"name": "unit-tests %s", "state": "FAILURE", "bucket": "fail"},
                  {"name": "format", "state": "SUCCESS", "bucket": "pass"}
                ]
                """.formatted(FAKE_TOKEN));

        String told = service.describeChecks(PR_URL);

        assertTrue(told.startsWith("Pull request checks: failing. 2 in total, 1 failed, 0 not finished."), told);
        assertTrue(told.contains("- unit-tests " + SecretRedactor.MASK + ": failed"), told);
        assertFalse(told.contains(FAKE_TOKEN), told);
        assertFalse(told.contains("format"), told);
        assertTrue(OutsideMarks.isIn(told), told);
    }

    @Test
    void rejectsNonPullRequestUrls() throws Exception {
        assertTrue(service.describeChecks("https://evil.example/owner/sample/pull/1").startsWith("Error:"));
        assertEquals(0, looks());
    }

    private void checks(String json) throws IOException {
        Files.writeString(ghChecksJson, json);
    }

    private MessageCardReadyEvent watchedCard() throws Exception {
        service.watchChecks(PR_URL, ORIGIN);
        await(() -> !notices.isEmpty());
        assertEquals(1, notices.size());
        return notices.getFirst();
    }

    private static String lines(MessageCardReadyEvent event) {
        return event.card().lines().toString();
    }

    private long looks() throws IOException {
        return Files.readString(ghLog).lines().filter(line -> line.startsWith("pr checks")).count();
    }

    private static void await(Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.call()) {
            assertTrue(System.nanoTime() < deadline, "timed out");
            Thread.sleep(10);
        }
    }

    private Path writeStubGh() throws IOException {
        Path stub = temp.resolve("stub-gh");
        String script = """
                #!/bin/sh
                printf '%%s\\n' "$*" >> '%s'
                if [ "$1" = "pr" ] && [ "$2" = "create" ]; then
                  count=$(cat '%s')
                  count=$((count + 1))
                  printf '%%s' "$count" > '%s'
                  head=''
                  prev=''
                  for arg in "$@"; do
                    if [ "$prev" = "--head" ]; then head="$arg"; fi
                    prev="$arg"
                  done
                  printf '{"url":"%s","headRefName":"%%s","state":"OPEN"}' "$head" > '%s'
                  printf '%s\\n'
                  exit 0
                fi
                if [ "$1" = "pr" ] && [ "$2" = "view" ]; then
                  if [ -f '%s' ]; then
                    cat '%s'
                    exit 0
                  fi
                  exit 1
                fi
                if [ "$1" = "pr" ] && [ "$2" = "checks" ]; then
                  cat '%s'
                  if grep -q '"fail"' '%s'; then exit 1; fi
                  exit 0
                fi
                if [ "$1" = "repo" ] && [ "$2" = "view" ]; then
                  printf 'main\\n'
                  exit 0
                fi
                exit 1
                """.formatted(ghLog, prCreateCount, prCreateCount, PR_URL, prStateFile, PR_URL,
                prStateFile, prStateFile, ghChecksJson, ghChecksJson);
        Files.writeString(stub, script, StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(stub, PosixFilePermissions.fromString("rwxr-xr-x"));
        return stub;
    }

    private Path writeStubGit() throws IOException {
        Path stub = temp.resolve("stub-git");
        String script = "#!/bin/sh\nprintf '%s\\n' \"$*\" >> '" + gitLog
                + "'\nexec /usr/bin/git -c maintenance.auto=false -c 'url." + bare.toUri()
                + ".insteadOf=" + GITHUB_URL + "' \"$@\"\n";
        Files.writeString(stub, script, StandardCharsets.UTF_8);
        Files.setPosixFilePermissions(stub, PosixFilePermissions.fromString("rwxr-xr-x"));
        return stub;
    }

    private static String git(Path dir, String... args) throws Exception {
        List<String> command = new ArrayList<>();
        command.add("/usr/bin/git");
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), String.join(" ", command) + "\n" + output);
        return output.strip();
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
