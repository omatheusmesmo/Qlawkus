package dev.omatheusmesmo.qlawkus.tool.shell;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.config.ShellConfig;
import io.quarkus.logging.Log;

/**
 * Builds the environment every shell command and PTY session starts with, so the two cannot drift:
 * only allowlisted process variables, then the workspace env file, then the secrets configured under
 * {@code qlawkus.shell.secret-env}. The process environment itself is never inherited.
 *
 * <p>
 * {@code GH_TOKEN} is never included, regardless of its source. When run-as is enabled, the
 * environment is the launcher's own scrubbed one, with no pass-through variable, no workspace env
 * file and no secret. GitHub requests go through {@link GitHubCommandBroker}; its child process gets
 * the token, while shell and PTY processes do not.
 * {@link #configuredSecrets()} still reports what was configured, so the startup check can name the
 * keys that are being ignored.
 */
@ApplicationScoped
public class ChildEnvironment {

    static final String GH_TOKEN = "GH_TOKEN";

    private static final Pattern VALID_NAME = Pattern.compile("[A-Z_][A-Z0-9_]*");

    private final ShellConfig shellConfig;
    private final WorkspaceConfinement workspaceConfinement;
    private final RunAsLauncher runAs;
    private final GitHubConnection github;

    @Inject
    public ChildEnvironment(ShellConfig shellConfig, WorkspaceConfinement workspaceConfinement, RunAsLauncher runAs,
            GitHubConnection github) {
        this.shellConfig = shellConfig;
        this.workspaceConfinement = workspaceConfinement;
        this.runAs = runAs;
        this.github = github;
    }

    /**
     * The environment for one new child process, built from the live process environment.
     */
    public Map<String, String> build() {
        if (runAs.enabled()) {
            return runAs.environment();
        }
        return compose(System.getenv(), shellConfig.envAllowlist(), workspaceConfinement.getWorkspaceEnv(),
                configuredSecrets());
    }

    /**
     * The secrets configured under {@code qlawkus.shell.secret-env}, with the token of the {@link GitHubConnection}
     * in use now as {@code GH_TOKEN}.
     */
    public Map<String, String> configuredSecrets() {
        Map<String, String> secrets = secretEnv(shellConfig);
        secrets.remove(GH_TOKEN);
        github.current().ifPresent(connection -> secrets.put(GH_TOKEN, connection.token()));
        return secrets;
    }

    /** The GitHub tokens that were in use before, which output can still hold. */
    Set<String> formerSecrets() {
        return github.formerTokens();
    }

    /**
     * The entries of {@code qlawkus.shell.secret-env} that actually have a value, keyed by
     * environment variable name. A PKCS12 keystore stores aliases in lower case, so a name saved there is
     * upper-cased back. When both spellings are present the lower-case one wins, since it is what the
     * keystore produces and natural ordering reads it last.
     */
    static Map<String, String> secretEnv(ShellConfig shellConfig) {
        Map<String, String> secrets = new LinkedHashMap<>();
        new TreeMap<>(shellConfig.secretEnv())
                .forEach((name, value) -> value.ifPresent(v -> secrets.put(name.toUpperCase(Locale.ROOT), v)));
        return secrets;
    }

    static Map<String, String> compose(Map<String, String> processEnv, List<String> allowlist,
            Map<String, String> workspaceEnv, Map<String, String> secrets) {
        Map<String, String> env = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : processEnv.entrySet()) {
            if (!GH_TOKEN.equals(entry.getKey()) && isAllowlisted(entry.getKey(), allowlist)) {
                env.put(entry.getKey(), entry.getValue());
            }
        }
        workspaceEnv.forEach((name, value) -> {
            if (!GH_TOKEN.equals(name)) {
                env.put(name, value);
            }
        });

        for (Map.Entry<String, String> secret : secrets.entrySet()) {
            String name = secret.getKey();
            String value = secret.getValue();
            if (GH_TOKEN.equals(name) || value == null || value.isBlank()) {
                continue;
            }
            if (!VALID_NAME.matcher(name).matches()) {
                Log.warnf("ShellTool: qlawkus.shell.secret-env name '%s' is not a valid environment variable name, skipped",
                        name);
                continue;
            }
            env.put(name, value);
        }
        return env;
    }

    private static boolean isAllowlisted(String name, List<String> allowlist) {
        String candidate = ShellTool.IS_WINDOWS ? name.toUpperCase(Locale.ROOT) : name;
        for (String rule : allowlist) {
            String entry = ShellTool.IS_WINDOWS ? rule.toUpperCase(Locale.ROOT) : rule;
            if (entry.endsWith("*") ? candidate.startsWith(entry.substring(0, entry.length() - 1)) : candidate.equals(entry)) {
                return true;
            }
        }
        return false;
    }
}
