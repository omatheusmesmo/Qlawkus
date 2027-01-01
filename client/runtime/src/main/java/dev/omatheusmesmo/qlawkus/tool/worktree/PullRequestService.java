package dev.omatheusmesmo.qlawkus.tool.worktree;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.MessageOrigin;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedger;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskLedgers;
import dev.omatheusmesmo.qlawkus.card.CardKind;
import dev.omatheusmesmo.qlawkus.card.CardState;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.card.MessageCardReadyEvent;
import dev.omatheusmesmo.qlawkus.card.OwnedText;
import dev.omatheusmesmo.qlawkus.card.UntrustedText;
import dev.omatheusmesmo.qlawkus.dto.PullRequestResult;
import dev.omatheusmesmo.qlawkus.guard.UntrustedFrame;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.tool.shell.ChildEnvironment;
import dev.omatheusmesmo.qlawkus.tool.shell.ConfinedPath;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubCommandBroker;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubConnection;
import dev.omatheusmesmo.qlawkus.tool.shell.GitHubCreatedItems;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;
import dev.omatheusmesmo.qlawkus.tool.shell.SecretRedactor;
import dev.omatheusmesmo.qlawkus.tool.shell.WorkspaceConfinement;
import dev.omatheusmesmo.qlawkus.tool.worktree.PullRequestChecks.Check;
import io.quarkus.logging.Log;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns a finished task worktree into a pull request through the GitHub broker, records it in the task ledger,
 * and watches its checks with a bounded in-memory one-time timer that sends one notice card with no model turn.
 * A restart loses pending check watchers; callers can still read checks with {@link #describeChecks(String)}.
 */
@ApplicationScoped
public class PullRequestService {

    /** The wait doubles from the first delay up to the longest one, so the watch ends after a little over two hours. */
    static final Duration FIRST_CHECK_DELAY = Duration.ofMinutes(1);
    static final Duration LONGEST_CHECK_DELAY = Duration.ofMinutes(15);
    static final int MAX_CHECK_ATTEMPTS = 12;
    /** A repository without checks still has none after this many looks. */
    static final int MAX_LOOKS_WITHOUT_CHECKS = 4;

    private static final int MAX_TITLE_CHARS = 160;
    private static final int MAX_JOB_NAME_CHARS = 160;
    private static final int MAX_BODY_FILES = 50;
    private static final int MAX_CARD_JOBS = 10;
    private static final int MAX_CHECKS_MESSAGE_CHARS = 4000;

    private static final List<String> SAFE = List.of("-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false",
            "-c", "status.showUntrackedFiles=all", "-c", "core.quotepath=false");
    private static final Set<String> FALLBACK_DEFAULT_BRANCHES = Set.of("main", "master");
    private static final Pattern PR_URL = Pattern
            .compile("^https://github\\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)/pull/([0-9]+)$");
    private static final Pattern GITHUB_REPO = Pattern
            .compile("^https://github\\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+?)(?:\\.git)?$");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final GitWorktrees worktrees;
    private final WorkspaceConfinement confinement;
    private final GitHubCommandBroker broker;
    private final TaskLedgers ledgers;
    private final SecretRedactor redactor;
    private final GitHubConnection connection;
    private final GitCommand git;
    private final OwnerChatDirectory ownerChats;
    private final Consumer<MessageCardReadyEvent> notices;
    private final ScheduledExecutorService timers;
    private final Duration firstDelay;
    private final Duration longestDelay;
    private final int maxAttempts;
    private final Map<String, ScheduledFuture<?>> watchers = new ConcurrentHashMap<>();

    @Inject
    public PullRequestService(GitWorktrees worktrees, WorkspaceConfinement confinement, GitHubCommandBroker broker,
            TaskLedgers ledgers, SecretRedactor redactor, GitHubConnection connection, RunAsLauncher runAs,
            ChildEnvironment environment, OwnerChatDirectory ownerChats, Event<MessageCardReadyEvent> notices,
            ScheduledExecutorService timers) {
        this(worktrees, confinement, broker, ledgers, redactor, connection, new GitCommand(runAs, environment),
                ownerChats, notices::fireAsync, timers, FIRST_CHECK_DELAY, LONGEST_CHECK_DELAY, MAX_CHECK_ATTEMPTS);
    }

    PullRequestService(GitWorktrees worktrees, WorkspaceConfinement confinement, GitHubCommandBroker broker,
            TaskLedgers ledgers, SecretRedactor redactor, GitHubConnection connection, GitCommand git,
            OwnerChatDirectory ownerChats, Consumer<MessageCardReadyEvent> notices, ScheduledExecutorService timers,
            Duration firstDelay, Duration longestDelay, int maxAttempts) {
        this.worktrees = worktrees;
        this.confinement = confinement;
        this.broker = broker;
        this.ledgers = ledgers;
        this.redactor = redactor;
        this.connection = connection;
        this.git = git;
        this.ownerChats = ownerChats;
        this.notices = notices;
        this.timers = timers;
        this.firstDelay = firstDelay;
        this.longestDelay = longestDelay;
        this.maxAttempts = maxAttempts;
    }

    public synchronized PullRequestResult openPullRequest(String worktreePath, String title,
            AgentDeliveryContext.Snapshot origin) {
        String cleanTitle = sanitizeTitle(title);
        if (cleanTitle.isEmpty()) {
            return refused("", "A pull request title is required.");
        }
        if (!worktrees.available()) {
            return refused("", "Git is not available.");
        }
        if (!broker.available()) {
            return refused("", "The GitHub connection is not available.");
        }
        Optional<Worktree> found = locateWorktree(worktreePath);
        if (found.isEmpty()) {
            return refused("", "That is not a worktree made here. List them first.");
        }
        Worktree worktree = found.get();
        Path dir = Path.of(worktree.path());
        if (!Files.isDirectory(dir)) {
            return refused(worktree.branch(), "The folder of the worktree does not exist.");
        }
        GitCommand.Result headResult = git.run(dir, SAFE, "symbolic-ref", "--quiet", "--short", "HEAD");
        if (!headResult.ok() || headResult.out().isBlank()) {
            return refused(worktree.branch(), "Check out a branch before opening a pull request.");
        }
        String branch = headResult.out().strip();
        if (branch.startsWith("-") || !git.run(dir, SAFE, "check-ref-format", "refs/heads/" + branch).ok()) {
            return refused(branch, "That branch name is not usable for a pull request.");
        }
        String defaultBranch = defaultBranch(dir);
        if (defaultBranch == null) {
            return refused(branch, "Could not tell which branch is the default one, so nothing was pushed.");
        }
        if (isDefaultBranch(branch, defaultBranch)) {
            return refused(branch, "Refusing to open a pull request from the default branch '" + branch + "'.");
        }
        String baseBranch = resolveBaseBranch(worktree, branch, defaultBranch);
        String conversation = origin == null ? null : origin.memoryId();
        String ownerRepo = ownerRepo(dir).orElse(null);

        Optional<String> existingUrl = findExistingRecordedPullRequest(conversation, dir, ownerRepo, branch);
        if (existingUrl.isPresent()) {
            return new PullRequestResult(true, true, existingUrl.get(), branch,
                    "This branch already has the pull request " + existingUrl.get()
                            + ". Nothing was committed or pushed now.");
        }

        String commitFailure = commitPendingChanges(dir, cleanTitle);
        if (commitFailure != null) {
            return refused(branch, commitFailure);
        }
        if (!hasCommitsAhead(dir, worktree, baseBranch)) {
            return refused(branch, "There are no changes or commits to open a pull request for.");
        }

        List<String> pushArgs = List.of("push", "--set-upstream", "origin",
                "refs/heads/" + branch + ":refs/heads/" + branch);
        GitHubCommandBroker.CommandResult pushed = broker.git(GitHubCommandBroker.encode(dir, pushArgs));
        if (pushed.rejected() || pushed.exitCode() != 0) {
            return refused(branch, "Push failed: " + safeError(pushed));
        }

        String body = buildBody(conversation, dir, worktree, baseBranch);
        List<String> createArgs = List.of("pr", "create", "--title", cleanTitle, "--body", body,
                "--base", baseBranch, "--head", branch);
        GitHubCommandBroker.CommandResult created = broker.gh(GitHubCommandBroker.encode(dir, createArgs));
        List<String> urls = GitHubCreatedItems.from(createArgs, created.exitCode(), created.stdout());
        if (created.rejected() || created.exitCode() != 0 || urls.isEmpty()) {
            return refused(branch, "Pull request creation failed: " + safeError(created));
        }

        String url = urls.getFirst();
        if (conversation != null && !conversation.isBlank()) {
            ledgers.recordCreated(conversation, url);
        }
        watchChecks(url, origin);
        return new PullRequestResult(true, false, url, branch, "Opened pull request " + url);
    }

    /** What the model is told about the checks: how many there are, and the names of those that did not pass. */
    public String describeChecks(String url) {
        String address = url == null ? "" : url.strip();
        PullRequestChecks result = readChecks(address);
        if (!result.readable()) {
            return "Error: " + result.problem();
        }
        List<Check> checks = result.checks();
        List<Check> open = checks.stream().filter(check -> check.failing() || check.pending()).toList();
        String summary = "Pull request checks: " + result.state().name().toLowerCase(Locale.ROOT) + ". " + checks.size()
                + " in total, " + result.failing().size() + " failed, "
                + checks.stream().filter(Check::pending).count() + " not finished.";
        if (open.isEmpty()) {
            return summary;
        }
        String names = open.stream()
                .map(check -> "- " + check.name() + ": " + (check.failing() ? "failed" : "not finished"))
                .collect(Collectors.joining("\n"));
        return UntrustedFrame.render("github-checks", address, summary, names, MAX_CHECKS_MESSAGE_CHARS);
    }

    PullRequestChecks readChecks(String url) {
        if (!PR_URL.matcher(url).matches()) {
            return PullRequestChecks.unreadable("expected the address of a GitHub pull request.");
        }
        if (!broker.available()) {
            return PullRequestChecks.unreadable("the GitHub connection is not available.");
        }
        GitHubCommandBroker.CommandResult result = broker.gh(GitHubCommandBroker.encode(confinement.getWorkspacePath(),
                List.of("pr", "checks", url, "--json", "name,state,bucket")));
        String stdout = result.stdout() == null ? "" : result.stdout().strip();
        if (!result.rejected() && stdout.startsWith("[")) {
            return parse(stdout);
        }
        String problem = safeError(result);
        return !result.rejected() && problem.contains("no checks reported") ? PullRequestChecks.of(List.of())
                : PullRequestChecks.unreadable(problem);
    }

    private PullRequestChecks parse(String json) {
        try {
            return PullRequestChecks.of(JSON.readTree(json).valueStream()
                    .map(item -> new Check(sanitizeJobName(item.path("name").asString("")),
                            item.path("state").asString(""), item.path("bucket").asString("")))
                    .toList());
        } catch (JacksonException malformed) {
            return PullRequestChecks.unreadable("could not read the answer of GitHub.");
        }
    }

    /** Arms a memory-only one-time timer that checks the PR a bounded number of times with no model turn. */
    void watchChecks(String url, AgentDeliveryContext.Snapshot origin) {
        if (!PR_URL.matcher(url).matches()) {
            return;
        }
        scheduleNext(url, origin, 1);
    }

    @PreDestroy
    void shutdown() {
        watchers.values().forEach(future -> future.cancel(false));
        watchers.clear();
    }

    private void scheduleNext(String url, AgentDeliveryContext.Snapshot origin, int attempt) {
        ScheduledFuture<?> previous = watchers.remove(url);
        if (previous != null) {
            previous.cancel(false);
        }
        try {
            ScheduledFuture<?> scheduled = timers.schedule(() -> pollChecks(url, origin, attempt),
                    delayBefore(attempt).toMillis(), TimeUnit.MILLISECONDS);
            watchers.put(url, scheduled);
        } catch (RejectedExecutionException stopping) {
            Log.debugf("Skipping check watcher for %s during shutdown", url);
        }
    }

    private Duration delayBefore(int attempt) {
        Duration doubled = firstDelay.multipliedBy(1L << Math.min(attempt - 1, 16));
        return doubled.compareTo(longestDelay) < 0 ? doubled : longestDelay;
    }

    private void pollChecks(String url, AgentDeliveryContext.Snapshot origin, int attempt) {
        try {
            PullRequestChecks result = readChecks(url);
            Optional<MessageCard> card = switch (result.state()) {
                case FAILING -> Optional.of(failureCard(url, result));
                case PASSING -> Optional.of(passingCard(url, result.checks().size()));
                case PENDING -> attempt < maxAttempts ? Optional.empty() : Optional.of(unfinishedCard(url));
                case NONE, UNKNOWN -> Optional.empty();
            };
            int limit = result.state() == PullRequestChecks.State.NONE
                    ? Math.min(maxAttempts, MAX_LOOKS_WITHOUT_CHECKS)
                    : maxAttempts;
            if (card.isEmpty() && attempt < limit) {
                scheduleNext(url, origin, attempt + 1);
                return;
            }
            watchers.remove(url);
            card.ifPresentOrElse(ready -> sendCheckNotice(origin, ready),
                    () -> Log.infof("Stopped watching the checks of %s after %d looks (%s)", url, attempt,
                            result.state()));
        } catch (RuntimeException failure) {
            watchers.remove(url);
            Log.warnf("Pull request check watcher failed for %s: %s", url, failure.getClass().getSimpleName());
        }
    }

    private void sendCheckNotice(AgentDeliveryContext.Snapshot origin, MessageCard card) {
        if (origin != null && nonBlank(origin.providerId()) && nonBlank(origin.chatId())) {
            notices.accept(new MessageCardReadyEvent(MessageOrigin.BACKGROUND_JOB,
                    origin.providerId(), origin.chatId(), card));
            return;
        }
        ownerChats.mostRecent().ifPresent(chat -> notices.accept(
                new MessageCardReadyEvent(MessageOrigin.BACKGROUND_JOB, chat.providerId(), chat.chatId(), card)));
    }

    private static MessageCard failureCard(String url, PullRequestChecks result) {
        List<Check> failing = result.failing();
        MessageCard.Builder card = MessageCard.builder(CardKind.NOTICE, CardState.FAILED,
                "Pull request checks failed")
                .line(new UntrustedText(url))
                .line(new OwnedText(failing.size() + " of " + result.checks().size() + " checks failed"
                        + (result.anyPending() ? ", and some are still running." : ".")));
        failing.stream().limit(MAX_CARD_JOBS)
                .forEach(check -> card.field(CardState.FAILED, "Failing job", new UntrustedText(check.name())));
        if (failing.size() > MAX_CARD_JOBS) {
            card.line(new OwnedText("Showing the first " + MAX_CARD_JOBS + " failing jobs."));
        }
        return card.build();
    }

    private static MessageCard unfinishedCard(String url) {
        return MessageCard.builder(CardKind.NOTICE, CardState.WORKING, "Pull request checks are still running")
                .line(new UntrustedText(url))
                .line(new OwnedText("I stopped watching them. Ask me for the checks when you want to know."))
                .build();
    }

    private static MessageCard passingCard(String url, int total) {
        return MessageCard.builder(CardKind.NOTICE, CardState.DONE, "Pull request checks passed")
                .line(new UntrustedText(url))
                .line(new OwnedText("Checks that passed: " + total + "."))
                .build();
    }

    private Optional<Worktree> locateWorktree(String worktreePath) {
        if (worktreePath == null || worktreePath.isBlank()) {
            return Optional.empty();
        }
        ConfinedPath confined = confinement.confineWorkdir(worktreePath);
        if (confined.blocked()) {
            return Optional.empty();
        }
        Path resolved = confined.path();
        return worktrees.list().stream()
                .filter(entry -> Path.of(entry.path()).equals(resolved))
                .findFirst();
    }

    private Optional<String> findExistingRecordedPullRequest(String conversation, Path dir, String ownerRepo,
            String branch) {
        if (conversation == null || conversation.isBlank() || ownerRepo == null) {
            return Optional.empty();
        }
        Optional<TaskLedger.Snapshot> snapshot = ledgers.snapshot(conversation);
        if (snapshot.isEmpty()) {
            return Optional.empty();
        }
        for (String url : snapshot.get().created().reversed()) {
            Matcher matcher = PR_URL.matcher(url);
            if (!matcher.matches() || !matcher.group(1).equalsIgnoreCase(ownerRepo)) {
                continue;
            }
            GitHubCommandBroker.CommandResult view = broker.gh(GitHubCommandBroker.encode(dir,
                    List.of("pr", "view", url, "--json", "url,headRefName,state")));
            if (view.rejected() || view.exitCode() != 0) {
                continue;
            }
            try {
                JsonNode node = JSON.readTree(view.stdout());
                String head = node.path("headRefName").asString("");
                String state = node.path("state").asString("").toUpperCase(Locale.ROOT);
                if (branch.equals(head) && !"CLOSED".equals(state) && !"MERGED".equals(state)) {
                    return Optional.of(url);
                }
            } catch (JacksonException ignored) {
                Log.debugf("Could not parse pr view response for %s", url);
            }
        }
        return Optional.empty();
    }

    private String defaultBranch(Path dir) {
        GitCommand.Result symbolic = git.run(dir, SAFE, "symbolic-ref", "--quiet", "--short",
                "refs/remotes/origin/HEAD");
        if (symbolic.ok()) {
            String value = symbolic.out().strip();
            if (value.startsWith("origin/")) {
                return value.substring("origin/".length());
            }
        }
        GitHubCommandBroker.CommandResult remote = broker.gh(GitHubCommandBroker.encode(dir,
                List.of("repo", "view", "--json", "defaultBranchRef", "--jq", ".defaultBranchRef.name")));
        if (!remote.rejected() && remote.exitCode() == 0) {
            String name = remote.stdout().strip();
            if (!name.isEmpty() && !name.contains("\n")) {
                return name;
            }
        }
        return null;
    }

    private static boolean isDefaultBranch(String branch, String defaultBranch) {
        if (defaultBranch != null && branch.equals(defaultBranch)) {
            return true;
        }
        return FALLBACK_DEFAULT_BRANCHES.contains(branch);
    }

    private static String resolveBaseBranch(Worktree worktree, String branch, String defaultBranch) {
        if (worktree.baseBranch() != null && !worktree.baseBranch().isBlank()
                && !worktree.baseBranch().equals(branch)) {
            return worktree.baseBranch();
        }
        return defaultBranch != null ? defaultBranch : "main";
    }

    private Optional<String> ownerRepo(Path dir) {
        GitCommand.Result remote = git.run(dir, SAFE, "config", "--get", "remote.origin.url");
        if (!remote.ok()) {
            return Optional.empty();
        }
        Matcher matcher = GITHUB_REPO.matcher(remote.out().strip());
        return matcher.matches() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    private String commitPendingChanges(Path dir, String title) {
        GitCommand.Result status = git.run(dir, SAFE, "status", "--porcelain", "--untracked-files=all",
                "--ignore-submodules=none");
        if (!status.ok()) {
            return "Could not read worktree status.";
        }
        if (status.out().isBlank()) {
            return null;
        }
        GitCommand.Result added = git.run(dir, SAFE, "add", "-A");
        if (!added.ok()) {
            return "Could not stage changes in the worktree.";
        }
        List<String> commitOptions = new ArrayList<>(SAFE);
        commitOptions.add("-c");
        commitOptions.add("commit.gpgsign=false");
        Optional<GitHubConnection.Connection> current = connection.current();
        current.flatMap(GitHubConnection.Connection::gitName).ifPresent(name -> {
            commitOptions.add("-c");
            commitOptions.add("user.name=" + name);
        });
        current.flatMap(GitHubConnection.Connection::gitEmail).ifPresent(email -> {
            commitOptions.add("-c");
            commitOptions.add("user.email=" + email);
        });
        GitCommand.Result committed = git.run(dir, commitOptions, "commit", "-m", title);
        if (!committed.ok()) {
            return "Could not commit changes: " + redactor.redact(committed.err().strip());
        }
        return null;
    }

    private boolean hasCommitsAhead(Path dir, Worktree worktree, String baseBranch) {
        String target = worktree.base() != null && !worktree.base().isBlank() ? worktree.base() : baseBranch;
        GitCommand.Result count = git.run(dir, SAFE, "rev-list", "--count", "HEAD", "--not", target);
        if (!count.ok()) {
            return true;
        }
        try {
            return Integer.parseInt(count.out().strip()) > 0;
        } catch (NumberFormatException ignored) {
            return true;
        }
    }

    /**
     * Only what the pull request itself shows, because it can be public: the files come from the commits and not from
     * the ledger, which also knows what the conversation did elsewhere, and a failing line stays here.
     */
    private String buildBody(String conversation, Path dir, Worktree worktree, String baseBranch) {
        String base = nonBlank(worktree.base()) ? worktree.base() : baseBranch;
        GitCommand.Result diff = git.run(dir, SAFE, "diff", "--name-only", base + "...HEAD");
        List<String> files = diff.ok() ? diff.out().lines().filter(PullRequestService::nonBlank).toList() : List.of();
        StringBuilder body = new StringBuilder("## What changed\n\n");
        files.stream().limit(MAX_BODY_FILES).forEach(file -> body.append("- `")
                .append(redactor.redact(file).replace('`', '_').replace("..", "_")).append("`\n"));
        if (files.isEmpty()) {
            body.append("See the commits.\n");
        } else if (files.size() > MAX_BODY_FILES) {
            body.append("- and ").append(files.size() - MAX_BODY_FILES).append(" more\n");
        }
        body.append("\n## Verification\n\n");
        Optional<TaskLedger.Verification> verification = nonBlank(conversation)
                ? ledgers.snapshot(conversation).flatMap(TaskLedger.Snapshot::lastVerification)
                : Optional.empty();
        body.append(
                verification.map(run -> "`" + run.kind() + "` " + (run.passed() ? "passed" : "failed") + " in the last run.")
                        .orElse("No test run was recorded."));
        return body.append("\n\n").append(GitHubCommandBroker.PULL_REQUEST_FOOTER).toString();
    }

    private String sanitizeTitle(String title) {
        if (title == null) {
            return "";
        }
        String singleLine = title.replaceAll("\\s+", " ").strip();
        while (singleLine.startsWith("/")) {
            singleLine = singleLine.substring(1).strip();
        }
        singleLine = redactor.redact(singleLine);
        return singleLine.length() <= MAX_TITLE_CHARS ? singleLine : singleLine.substring(0, MAX_TITLE_CHARS);
    }

    private String sanitizeJobName(String name) {
        String clean = UntrustedFrame.defuse(redactor.redact(name == null ? "" : name.replaceAll("\\s+", " ").strip()));
        return clean.length() <= MAX_JOB_NAME_CHARS ? clean : clean.substring(0, MAX_JOB_NAME_CHARS);
    }

    private String safeError(GitHubCommandBroker.CommandResult result) {
        String text = result.stderr() == null || result.stderr().isBlank() ? result.stdout() : result.stderr();
        String clean = redactor.redact(text == null ? "" : text.replaceAll("\\s+", " ").strip());
        return clean.isEmpty() ? "command exited with " + result.exitCode() : clean;
    }

    private static PullRequestResult refused(String branch, String message) {
        return new PullRequestResult(false, false, "", branch == null ? "" : branch, message);
    }

    private static boolean nonBlank(String value) {
        return value != null && !value.isBlank();
    }
}
