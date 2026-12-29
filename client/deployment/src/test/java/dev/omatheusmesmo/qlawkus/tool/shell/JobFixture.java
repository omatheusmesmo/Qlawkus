package dev.omatheusmesmo.qlawkus.tool.shell;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;

import dev.omatheusmesmo.qlawkus.dto.SecurityResult;
import dev.omatheusmesmo.qlawkus.guard.canary.Canary;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import io.opentelemetry.api.trace.Tracer;

/**
 * Builds a {@link JobRegistry} by hand around the shell collaborators of {@link RunAsShellFixture}, with the
 * real {@link SecretRedactor} so a test can plant a secret and look for it.
 */
final class JobFixture {

    static final JobLimits LIMITS = new JobLimits(4, Duration.ofHours(2), 16L << 20, Duration.ofHours(24));

    final RunAsShellFixture shell;

    final Path directory;

    final CommandFilter filter = mock(CommandFilter.class);

    Canary canary = Canary.off();

    JobFixture(Path root) throws Exception {
        shell = new RunAsShellFixture(Files.createDirectories(root.resolve("workspace")));
        directory = root.resolve("jobs");
        when(filter.check(any())).thenReturn(new SecurityResult(false, "", "", ""));
    }

    JobRegistry registry() {
        return registry(RunAsLauncher.disabled(), LIMITS);
    }

    JobRegistry registry(JobLimits limits) {
        return registry(RunAsLauncher.disabled(), limits);
    }

    JobRegistry registry(RunAsLauncher launcher, JobLimits limits) {
        return registry(launcher, limits, AgentMeters.disabled());
    }

    JobRegistry registry(RunAsLauncher launcher, JobLimits limits, AgentMeters meters) {
        return registry(launcher, limits, meters, null);
    }

    JobRegistry registry(Tracer tracer) {
        return registry(RunAsLauncher.disabled(), LIMITS, AgentMeters.disabled(), tracer);
    }

    JobRegistry registry(CommandFilter commandFilter) {
        RunAsLauncher launcher = RunAsLauncher.disabled();
        SecretRedactor redactor = new SecretRedactor(shell.childEnvironment(launcher));
        return new JobRegistry(launcher, shell.childEnvironment(launcher), shell.confinement, commandFilter, redactor,
                LIMITS, AgentMeters.disabled(), directory, Clock.systemUTC(), null, (providerId, chatId, text) -> {
                });
    }

    JobRegistry registry(JobLimits limits, JobFinishedNotifier notifier) {
        return registry(RunAsLauncher.disabled(), limits, AgentMeters.disabled(), null, notifier);
    }

    JobRegistry registry(RunAsLauncher launcher, JobLimits limits, AgentMeters meters, Tracer tracer) {
        return registry(launcher, limits, meters, tracer, (providerId, chatId, text) -> {
        });
    }

    JobRegistry registry(RunAsLauncher launcher, JobLimits limits, AgentMeters meters, Tracer tracer,
            JobFinishedNotifier notifier) {
        SecretRedactor redactor = new SecretRedactor(shell.childEnvironment(launcher), canary);
        return new JobRegistry(launcher, shell.childEnvironment(launcher), shell.confinement, filter, redactor,
                limits, meters, directory, Clock.systemUTC(), tracer, notifier);
    }
}
