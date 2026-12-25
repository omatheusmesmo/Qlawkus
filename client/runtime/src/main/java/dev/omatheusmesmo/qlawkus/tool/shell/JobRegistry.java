package dev.omatheusmesmo.qlawkus.tool.shell;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import dev.omatheusmesmo.qlawkus.dto.JobInfo;
import dev.omatheusmesmo.qlawkus.dto.JobOutput;
import dev.omatheusmesmo.qlawkus.dto.SecurityResult;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.quarkus.logging.Log;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.Tracer;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Runs shell commands in the background for the conversation that started them, so a build or a test run is not
 * cut by the limit of the shell tool and does not hold a turn open.
 *
 * <p>A job goes through the same checks and the same launcher as {@link ShellTool}: the command filter, the
 * workspace confinement, the run-as launcher with its scrubbed environment. Its output (standard output and
 * standard error, merged) is redacted line by line before it is written to a file under the agent state root, so
 * the file holds no secret and a process that can read the workspace cannot read around the redaction. The
 * directory is private to the agent user for the same reason.
 *
 * <p>A job belongs to the conversation that started it. Another conversation sees it as an id that does not exist.
 * Jobs do not survive a restart: shutdown stops them, and the files of the previous run are deleted at start.
 *
 * <p>It is bounded by {@link JobLimits}: how many run at once, how long one runs ({@code timed_out}), how much of
 * its output is kept (the oldest part is dropped) and how long a finished job stays listed.
 */
@ApplicationScoped
public class JobRegistry {

    public static final String DIRECTORY = "jobs";

    static final int LINE_LIMIT = 16 * 1024;

    static final int DEFAULT_SLICE = 8 * 1024;

    static final int MAX_SLICE = 64 * 1024;

    static final int LABEL_LIMIT = 80;

    private static final String RUNNING = "running";

    private static final String EXITED = "exited";

    private static final String KILLED = "killed";

    private static final String TIMED_OUT = "timed_out";

    private static final String REFUSED = "refused";

    public static final String UNKNOWN = "unknown";

    private static final String UNKNOWN_MESSAGE = "No job with that id in this conversation.";

    private static final long PUMP_JOIN_SECONDS = 5;

    private final RunAsLauncher runAs;
    private final ChildEnvironment childEnvironment;
    private final WorkspaceConfinement confinement;
    private final CommandFilter commandFilter;
    private final SecretRedactor redactor;
    private final JobLimits limits;
    private final AgentMeters meters;
    private final Path directory;
    private final Clock clock;
    private final JobTracing tracing;
    private final JobFinishedNotifier notifier;
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timers = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "qlawkus-job-timer");
        thread.setDaemon(true);
        return thread;
    });
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final SecureRandom random = new SecureRandom();
    private final Object startLock = new Object();

    @Inject
    public JobRegistry(RunAsLauncher runAs, ChildEnvironment childEnvironment, WorkspaceConfinement confinement,
            CommandFilter commandFilter, SecretRedactor redactor, ShellConfig shellConfig, AgentMeters meters,
            AgentConfig agentConfig, Instance<Tracer> tracer, JobFinishedNotifier notifier) {
        this(runAs, childEnvironment, confinement, commandFilter, redactor, limitsOf(shellConfig.jobs()), meters,
                Path.of(agentConfig.state().root(), DIRECTORY), Clock.systemUTC(), JobTracing.of(tracer), notifier);
    }

    public JobRegistry(RunAsLauncher runAs, ChildEnvironment childEnvironment, WorkspaceConfinement confinement,
            CommandFilter commandFilter, SecretRedactor redactor, JobLimits limits, AgentMeters meters, Path directory,
            Clock clock, Tracer tracer, JobFinishedNotifier notifier) {
        this(runAs, childEnvironment, confinement, commandFilter, redactor, limits, meters, directory, clock,
                JobTracing.of(tracer), notifier);
    }

    private JobRegistry(RunAsLauncher runAs, ChildEnvironment childEnvironment, WorkspaceConfinement confinement,
            CommandFilter commandFilter, SecretRedactor redactor, JobLimits limits, AgentMeters meters, Path directory,
            Clock clock, JobTracing tracing, JobFinishedNotifier notifier) {
        this.runAs = runAs;
        this.childEnvironment = childEnvironment;
        this.confinement = confinement;
        this.commandFilter = commandFilter;
        this.redactor = redactor;
        this.limits = limits;
        this.meters = meters;
        this.directory = directory;
        this.clock = clock;
        this.tracing = tracing;
        this.notifier = notifier;
        restore();
    }

    private static JobLimits limitsOf(ShellConfig.Jobs config) {
        return new JobLimits(config.maxRunning(), config.maxRuntime(), config.maxOutputBytes(), config.retention());
    }

    /**
     * Starts {@code command} for {@code owner} and returns at once. A refusal (a blocked command, a workdir outside
     * the workspace, too many running jobs) comes back as a job in state {@code refused} with the reason, and
     * nothing is started.
     */
    public JobInfo start(String owner, String command, String workdir, String label) {
        return start(owner, command, workdir, label, null, null);
    }

    /**
     * As {@link #start(String, String, String, String)}, and when the job ends by itself or runs out of time, one
     * line is sent to the chat {@code chatId} of {@code providerId}. Without a chat nothing is sent.
     */
    public JobInfo start(String owner, String command, String workdir, String label, String providerId,
            String chatId) {
        sweep();
        if (owner == null || owner.isBlank()) {
            return refused("A job needs a conversation to belong to.");
        }
        if (command == null || command.isBlank()) {
            return refused("The command is empty.");
        }
        SecurityResult commandCheck = commandFilter.check(command);
        if (commandCheck.blocked()) {
            return refused(redactor.redact(commandCheck.toString()));
        }
        SecurityResult pathCheck = confinement.check(workdir);
        if (!pathCheck.blocked() && workdir != null && !workdir.isBlank()) {
            pathCheck = confinement.ensureWorkdirExists(workdir);
        }
        if (pathCheck.blocked()) {
            return refused(redactor.redact(pathCheck.toString()));
        }
        Path dir = confinement.resolveCanonical(workdir);
        if (!Files.isDirectory(dir)) {
            return refused("Working directory does not exist or is not a directory: " + dir);
        }
        synchronized (startLock) {
            long running = jobs.values().stream().filter(Job::isRunning).count();
            if (running >= limits.maxRunning()) {
                return refused("Too many jobs are running (" + running + " of " + limits.maxRunning()
                        + "). Wait for one to finish or stop one with stopJob.");
            }
            return launch(owner, command, dir, label, providerId, chatId);
        }
    }

    private JobInfo launch(String owner, String command, Path dir, String label, String providerId,
            String chatId) {
        String id = newId();
        Job job;
        try {
            Files.createDirectories(directory, privateDirectory());
            job = new Job(id, owner, abbreviate(redactor.redact(label)), redactor.redact(command),
                    clock.instant(), new JobOutputFile(directory.resolve(id + ".log"), limits.maxOutputBytes()));
        } catch (IOException e) {
            Log.errorf(e, "Jobs: cannot prepare the output file for a job");
            return refused("Cannot prepare the job output: " + e.getMessage());
        }
        Process process;
        try {
            ProcessBuilder builder = new ProcessBuilder()
                    .command(runAs.command(ShellTool.shellCommand(command)))
                    .directory(dir.toFile())
                    .redirectErrorStream(true);
            builder.environment().clear();
            builder.environment().putAll(childEnvironment.build());
            process = builder.start();
        } catch (RunAsLauncher.LauncherException e) {
            job.output.delete();
            return refused(redactor.redact(runAs.failureMessage(e.getMessage())));
        } catch (IOException e) {
            job.output.delete();
            return refused("Failed to start the command: " + redactor.redact(e.getMessage()));
        }
        job.process = process;
        job.providerId = providerId;
        job.chatId = chatId;
        jobs.put(id, job);
        persist(job);
        meters.shellJobStarted();
        job.span = tracing.begin();
        job.pump = workers.submit(() -> pump(job));
        job.timeout = timers.schedule(() -> expire(job), limits.maxRuntime().toMillis(), TimeUnit.MILLISECONDS);
        process.onExit().thenRunAsync(() -> complete(job), workers);
        Log.infof("Jobs: started job %s (%s)", id, job.label);
        return info(job);
    }

    public JobInfo status(String owner, String id) {
        sweep();
        Job job = find(owner, id);
        return job == null ? unknown(id) : info(job);
    }

    /**
     * A bounded slice of the redacted output of the job. {@code fromOffset} null returns the tail; {@code maxBytes}
     * defaults to {@value #DEFAULT_SLICE} and never exceeds {@value #MAX_SLICE}.
     */
    public JobOutput output(String owner, String id, Long fromOffset, Integer maxBytes) {
        sweep();
        Job job = find(owner, id);
        if (job == null) {
            return new JobOutput(id, "", 0, 0, 0, true, UNKNOWN_MESSAGE);
        }
        int max = maxBytes == null || maxBytes <= 0 ? DEFAULT_SLICE : Math.min(maxBytes, MAX_SLICE);
        try {
            JobOutputFile.Slice slice = job.output.read(fromOffset, max);
            return new JobOutput(id, slice.text(), slice.from(), slice.next(), slice.total(), !job.isRunning(), null);
        } catch (IOException e) {
            Log.warnf("Jobs: cannot read the output of job %s: %s", id, e.getMessage());
            return new JobOutput(id, "", 0, 0, 0, !job.isRunning(), "The output cannot be read: " + e.getMessage());
        }
    }

    /** Stops the job and every process it started. A job that already ended keeps its outcome. */
    public JobInfo stop(String owner, String id) {
        return stop(find(owner, id), id);
    }

    /**
     * Stops a job of any conversation. For the owner's console only: the model reaches jobs through
     * {@link #stop(String, String)}, which stays scoped to its conversation.
     */
    public JobInfo stopAny(String id) {
        return stop(id == null ? null : jobs.get(id), id);
    }

    private JobInfo stop(Job job, String id) {
        if (job == null) {
            return unknown(id);
        }
        if (!end(job, KILLED, null, "Stopped on request.")) {
            return info(job, "The job had already ended.");
        }
        runAs.destroyTree(job.process);
        Log.infof("Jobs: stopped job %s (%s)", job.id, job.label);
        return info(job);
    }

    /** Whether {@code owner} has a job, running or kept after it ended. */
    public boolean hasJobs(String owner) {
        sweep();
        return jobs.values().stream().anyMatch(job -> job.owner.equals(owner));
    }

    public List<JobInfo> list(String owner) {
        return listWhere(job -> job.owner.equals(owner));
    }

    /** The jobs of every conversation, oldest first. For the owner's console, not for a tool. */
    public List<JobInfo> listAll() {
        return listWhere(job -> true);
    }

    private List<JobInfo> listWhere(Predicate<Job> filter) {
        sweep();
        return jobs.values().stream()
                .filter(filter)
                .sorted(Comparator.comparing((Job job) -> job.startedAt))
                .map(this::info)
                .toList();
    }

    /** Stops every running job and records {@code reason}; used when the application stops. */
    public void stopAll(String reason) {
        for (Job job : jobs.values()) {
            if (end(job, KILLED, null, "Stopped: " + reason + ".")) {
                runAs.destroyTree(job.process);
                Log.infof("Jobs: stopped job %s (%s): %s", job.id, job.label, reason);
            }
        }
    }

    @PreDestroy
    void close() {
        stopAll("shutdown");
        timers.shutdownNow();
        workers.shutdownNow();
    }

    private void expire(Job job) {
        if (end(job, TIMED_OUT, null, "Stopped after " + limits.maxRuntime() + ", the longest a job may run.")) {
            runAs.destroyTree(job.process);
            Log.warnf("Jobs: job %s (%s) stopped after %s", job.id, job.label, limits.maxRuntime());
            announce(job, "Job \"" + oneLine(job.label) + "\" timed out after " + elapsed(job) + " and was stopped.");
        }
    }

    private void complete(Job job) {
        try {
            job.pump.get(PUMP_JOIN_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            Log.debugf("Jobs: output of job %s still open after the process ended", job.id);
        }
        if (end(job, EXITED, job.process.exitValue(), null)) {
            announce(job, "Job \"" + oneLine(job.label) + "\" finished with code " + job.exitCode + " after "
                    + elapsed(job) + ".");
        }
        job.timeout.cancel(false);
    }

    private void announce(Job job, String text) {
        if (job.providerId == null || job.chatId == null) {
            return;
        }
        try {
            notifier.finished(job.providerId, job.chatId, text);
        } catch (RuntimeException e) {
            Log.warnf("Jobs: could not tell the chat that job %s ended: %s", job.id, e.getMessage());
        }
    }

    private static String oneLine(String text) {
        return text.replaceAll("\\p{Cntrl}+", " ").strip();
    }

    private static String elapsed(Job job) {
        return JobDurations.format(Duration.between(job.startedAt, job.endedAt).toMillis());
    }

    private boolean end(Job job, String state, Integer exitCode, String message) {
        synchronized (job.ending) {
            if (!job.isRunning()) {
                return false;
            }
            job.state = state;
            job.exitCode = exitCode;
            job.message = message;
            job.endedAt = clock.instant();
            meters.shellJobFinished(state, Duration.between(job.startedAt, job.endedAt));
            tracing.end(job.span, state, exitCode);
            persist(job);
            return true;
        }
    }

    private void pump(Job job) {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        try (InputStream in = job.process.getInputStream()) {
            int next;
            while ((next = in.read()) >= 0) {
                line.write(next);
                if (next == '\n' || line.size() >= LINE_LIMIT) {
                    write(job, line);
                }
            }
            write(job, line);
        } catch (IOException e) {
            Log.debugf("Jobs: output of job %s closed: %s", job.id, e.getMessage());
        }
    }

    private void write(Job job, ByteArrayOutputStream line) {
        if (line.size() == 0) {
            return;
        }
        String text = new String(line.toByteArray(), StandardCharsets.UTF_8);
        line.reset();
        try {
            job.output.append(redactor.redact(text).getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.warnf("Jobs: cannot write the output of job %s: %s", job.id, e.getMessage());
        }
    }

    private void sweep() {
        Instant cutoff = clock.instant().minus(limits.retention());
        for (Job job : jobs.values()) {
            Instant endedAt = job.endedAt;
            if (endedAt != null && endedAt.isBefore(cutoff) && jobs.remove(job.id, job)) {
                job.output.delete();
                deleteQuietly(recordFile(job.id));
            }
        }
    }

    /**
     * Takes up what the previous run left. A record that says running was cut short by a restart or a crash: its
     * process is gone, so it becomes {@code killed}, and its output stays readable until retention removes it.
     * A record that cannot be read, or an output with no record, is deleted.
     */
    private void restore() {
        if (!Files.isDirectory(directory)) {
            return;
        }
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : files.toList()) {
                String name = file.getFileName().toString();
                if (name.endsWith(".json")) {
                    restoreRecord(file, name.substring(0, name.length() - ".json".length()));
                }
            }
        } catch (IOException e) {
            Log.warnf("Jobs: could not list %s: %s", directory, e.getMessage());
            return;
        }
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : files.toList()) {
                String name = file.getFileName().toString();
                if (name.endsWith(".log") && !jobs.containsKey(name.substring(0, name.length() - ".log".length()))) {
                    deleteQuietly(file);
                }
            }
        } catch (IOException e) {
            Log.warnf("Jobs: could not list %s: %s", directory, e.getMessage());
        }
    }

    private void restoreRecord(Path file, String id) {
        Path log = directory.resolve(id + ".log");
        try {
            JobRecord record = JobRecordJson.read(Files.readString(file));
            if (!record.id().equals(id) || !Files.isRegularFile(log)) {
                throw new IllegalArgumentException("the record does not match its file");
            }
            Job job = new Job(id, record.owner(), record.label(), record.command(), record.startedAt(),
                    JobOutputFile.reopen(log, limits.maxOutputBytes(), record.dropped()));
            job.state = record.state();
            job.exitCode = record.exitCode();
            job.message = record.message();
            job.endedAt = record.endedAt();
            if (RUNNING.equals(record.state())) {
                job.state = KILLED;
                job.message = "The application restarted while the job ran, so it was stopped.";
                job.endedAt = Instant.ofEpochMilli(Files.getLastModifiedTime(file).toMillis());
                persist(job);
            }
            jobs.put(id, job);
        } catch (IOException | RuntimeException e) {
            Log.warnf("Jobs: dropping the unreadable record %s: %s", file.getFileName(), e.getMessage());
            deleteQuietly(file);
            deleteQuietly(log);
        }
    }

    private void persist(Job job) {
        JobRecord record = new JobRecord(job.id, job.owner, job.label, job.command, job.startedAt, job.endedAt,
                job.state, job.exitCode, job.message, job.output.dropped());
        Path target = recordFile(job.id);
        Path temporary = directory.resolve(job.id + ".json.tmp");
        try {
            Files.writeString(temporary, JobRecordJson.write(record));
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Log.warnf("Jobs: could not record job %s: %s", job.id, e.getMessage());
            deleteQuietly(temporary);
        }
    }

    private Path recordFile(String id) {
        return directory.resolve(id + ".json");
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            Log.warnf("Jobs: could not delete %s: %s", file.getFileName(), e.getMessage());
        }
    }

    private Job find(String owner, String id) {
        Job job = id == null ? null : jobs.get(id);
        return job != null && job.owner.equals(owner) ? job : null;
    }

    private String newId() {
        byte[] bytes = new byte[16];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String abbreviate(String label) {
        String text = label == null ? "" : label.strip();
        return text.length() <= LABEL_LIMIT ? text : text.substring(0, LABEL_LIMIT);
    }

    private FileAttribute<?>[] privateDirectory() {
        if (directory.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            return new FileAttribute<?>[] {
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")) };
        }
        return new FileAttribute<?>[0];
    }

    private JobInfo refused(String message) {
        return new JobInfo("", "", "", REFUSED, null, 0, 0, message);
    }

    private JobInfo unknown(String id) {
        return new JobInfo(id == null ? "" : id, "", "", UNKNOWN, null, 0, 0, UNKNOWN_MESSAGE);
    }

    private JobInfo info(Job job) {
        return info(job, job.message);
    }

    private JobInfo info(Job job, String message) {
        Instant until = job.endedAt == null ? clock.instant() : job.endedAt;
        return new JobInfo(job.id, job.label, job.command, job.state, job.exitCode,
                Duration.between(job.startedAt, until).toMillis(), job.output.total(), message);
    }

    private static final class Job {

        final String id;
        final String owner;
        final String label;
        final String command;
        final Instant startedAt;
        final JobOutputFile output;
        final Object ending = new Object();
        volatile Process process;
        volatile Future<?> pump;
        volatile ScheduledFuture<?> timeout;
        volatile String state = RUNNING;
        volatile Integer exitCode;
        volatile String message;
        volatile Instant endedAt;
        volatile Span span = Span.getInvalid();
        volatile String providerId;
        volatile String chatId;

        Job(String id, String owner, String label, String command, Instant startedAt, JobOutputFile output) {
            this.id = id;
            this.owner = owner;
            this.label = label;
            this.command = command;
            this.startedAt = startedAt;
            this.output = output;
        }

        boolean isRunning() {
            return RUNNING.equals(state);
        }
    }
}
