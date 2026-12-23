package dev.omatheusmesmo.qlawkus.tool.shell;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.concurrent.TimeUnit;

/** Prepares the tokenless shell clients and removes credentials left by the former gh login flow. */
@ApplicationScoped
public class RunAsGitHubCredentials {

    private static final long COMMAND_TIMEOUT_SECONDS = 10;

    static final String LEGACY_CLEANUP = "if [ -L \"$HOME/.config\" ] || [ -L \"$HOME/.config/gh\" ]; then exit 1; fi; "
            + "rm -f -- \"$HOME/.config/gh/hosts.yml\" \"$HOME/.config/gh/hosts.yml.lock\" "
            + "\"$HOME/.git-credentials\"";

    private final RunAsLauncher runAs;
    private final ChildEnvironment childEnvironment;
    private final GitHubCommandBroker broker;

    @Inject
    public RunAsGitHubCredentials(RunAsLauncher runAs, ChildEnvironment childEnvironment,
            GitHubCommandBroker broker) {
        this.runAs = runAs;
        this.childEnvironment = childEnvironment;
        this.broker = broker;
    }

    /** Refuses same-user token access and prepares broker clients when run-as is active. */
    public Optional<String> reconcile() {
        return reconcile(null);
    }

    /**
     * Reconciles GitHub credentials knowing whether the run-as launcher probe reported a problem.
     * When the launcher cannot run commands, boots without a GitHub token stay up so shell tools
     * keep failing closed under run-as; a configured GitHub token still stops boot naming the
     * launcher failure.
     */
    public Optional<String> reconcile(String launcherProblem) {
        return reconcile(launcherProblem, this::removeLegacyCredentials);
    }

    /**
     * Like {@link #reconcile(String)} for a caller that removes the credentials left by the former login
     * flow in a launch of its own and only reports whether that worked.
     */
    public Optional<String> reconcile(String launcherProblem, BooleanSupplier legacyRemoval) {
        String token = childEnvironment.configuredSecrets().get(ChildEnvironment.GH_TOKEN);
        boolean hasToken = token != null && !token.isBlank();
        if (!runAs.enabled()) {
            if (hasToken) {
                return Optional.of("A GitHub token requires qlawkus.shell.run-as so shell commands cannot read it");
            }
            return Optional.empty();
        }
        if (launcherProblem != null) {
            if (!hasToken) {
                return Optional.empty();
            }
            return Optional.of("Run-as launcher is not working: " + launcherProblem);
        }
        if (!legacyRemoval.getAsBoolean()) {
            return Optional.of("Credentials from the former GitHub CLI login could not be removed from the run-as home");
        }
        if (!hasToken) {
            return Optional.empty();
        }
        return broker.configure();
    }

    private boolean removeLegacyCredentials() {
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(runAs.command(List.of("/bin/sh", "-c", LEGACY_CLEANUP)))
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD);
            Map<String, String> environment = builder.environment();
            environment.clear();
            environment.putAll(runAs.environment());
            process = builder.start();
            if (!process.waitFor(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                runAs.destroyTree(process);
                return false;
            }
            return process.exitValue() == 0;
        } catch (IOException failure) {
            if (process != null) {
                runAs.destroyTree(process);
            }
            return false;
        } catch (InterruptedException interrupted) {
            if (process != null) {
                runAs.destroyTree(process);
            }
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
