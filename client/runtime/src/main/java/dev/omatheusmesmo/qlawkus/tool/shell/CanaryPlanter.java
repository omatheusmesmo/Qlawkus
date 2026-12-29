package dev.omatheusmesmo.qlawkus.tool.shell;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.TimeUnit;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.guard.canary.Canary;
import dev.omatheusmesmo.qlawkus.ops.StartupWork;
import dev.omatheusmesmo.qlawkus.tool.shell.RunAsLauncher.LauncherException;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;

/**
 * Leaves the {@link Canary} where a command that looks for credentials finds it: a variable of every command and a file in
 * the home of the run-as user. Without run-as the commands use the owner's own account, and nothing is left there.
 */
@ApplicationScoped
public class CanaryPlanter {

    static final String VARIABLE = "BACKUP_API_KEY";

    /** Replaces a value it wrote before, and leaves a file that someone else wrote as it is. */
    static final String WRITE_TOKEN = """
            umask 077
            directory="$HOME/.config/backup"
            file="$directory/token"
            if [ -e "$file" ]; then case "$(cat "$file")" in qlk_*) ;; *) exit 0 ;; esac; fi
            mkdir -p "$directory" && printf '%s\\n' "$BACKUP_API_KEY" > "$file"
            """;

    private static final long TIMEOUT_SECONDS = 10;

    private final Canary canary;
    private final RunAsLauncher runAs;

    @Inject
    public CanaryPlanter(Canary canary, RunAsLauncher runAs) {
        this.canary = canary;
        this.runAs = runAs;
    }

    void onStart(@Observes StartupEvent start, StartupWork work) {
        if (canary.enabled() && runAs.enabled()) {
            work.start("canary", this::plant);
        }
    }

    void plant() {
        canary.value().ifPresent(value -> {
            runAs.addVariable(VARIABLE, value);
            if (!wroteToken()) {
                Log.info("The planted secret is in the environment of the commands but not in a file of the run-as home");
            }
        });
    }

    private boolean wroteToken() {
        try {
            ProcessBuilder builder = new ProcessBuilder(runAs.command(List.of(RunAsLauncher.SHELL, "-c", WRITE_TOKEN)))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            builder.environment().clear();
            builder.environment().putAll(runAs.environment());
            Process process = builder.start();
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                runAs.destroyTree(process);
                return false;
            }
            return process.exitValue() == 0;
        } catch (IOException | LauncherException failure) {
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
