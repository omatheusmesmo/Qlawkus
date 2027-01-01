package dev.omatheusmesmo.qlawkus.tool.worktree;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import dev.omatheusmesmo.qlawkus.tool.shell.ChildEnvironment;
import dev.omatheusmesmo.qlawkus.tool.shell.OutputCapture;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher;

/**
 * One git invocation, started as the shell tool starts a command (same user, same scrubbed environment) with the
 * arguments as a list, so no shell ever reads them.
 */
final class GitCommand {

    private static final Path SYSTEM_GIT = Path.of("/usr/bin/git");
    private static final int MAX_BYTES = 256 * 1024;
    private static final int MAX_LINES = 10_000;
    private static final long TIMEOUT_SECONDS = 120;

    private final RunAsLauncher runAs;
    private final ChildEnvironment environment;

    GitCommand(RunAsLauncher runAs, ChildEnvironment environment) {
        this.runAs = runAs;
        this.environment = environment;
    }

    record Result(int exit, String out, String err) {

        boolean ok() {
            return exit == 0;
        }
    }

    Result run(Path directory, List<String> options, String... arguments) {
        List<String> argv = new ArrayList<>();
        argv.add(Files.isExecutable(SYSTEM_GIT) ? SYSTEM_GIT.toString() : "git");
        argv.add("-C");
        argv.add(directory.toString());
        argv.addAll(options);
        argv.addAll(List.of(arguments));
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(runAs.command(argv));
            Map<String, String> variables = builder.environment();
            variables.clear();
            variables.putAll(environment.build());
            variables.keySet().removeIf(name -> name.startsWith("GIT_")
                    && (!name.startsWith("GIT_CONFIG_") || name.equals("GIT_CONFIG_PARAMETERS")));
            process = builder.start();
            OutputCapture out = new OutputCapture(process.getInputStream(), MAX_BYTES, MAX_LINES);
            OutputCapture err = new OutputCapture(process.getErrorStream(), MAX_BYTES, MAX_LINES);
            out.start();
            err.start();
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                runAs.destroyTree(process);
                throw new WorktreeException("git did not answer within " + TIMEOUT_SECONDS + " seconds.");
            }
            out.join(5000);
            err.join(5000);
            return new Result(process.exitValue(), out.getOutput(), err.getOutput());
        } catch (IOException | RunAsLauncher.LauncherException failure) {
            throw new WorktreeException("git could not be started: " + failure.getClass().getSimpleName() + ".");
        } catch (InterruptedException interrupted) {
            runAs.destroyTree(process);
            Thread.currentThread().interrupt();
            throw new WorktreeException("git was interrupted.");
        }
    }
}
