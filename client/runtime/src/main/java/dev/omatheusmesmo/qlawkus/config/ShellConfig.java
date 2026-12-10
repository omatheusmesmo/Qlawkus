package dev.omatheusmesmo.qlawkus.config;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.shell")
public interface ShellConfig {

    /**
     * Maximum number of simultaneously running processes.
     */
    @WithDefault("10")
    int maxConcurrent();

    /**
     * Default command timeout in seconds. Used when runCommand is called without explicit timeout.
     */
    @WithDefault("30")
    int defaultTimeout();

    /**
     * The bounds on background jobs.
     */
    interface Jobs {

        /**
         * Maximum number of jobs running at once, across all conversations. A job started past it is refused.
         */
        @WithDefault("4")
        int maxRunning();

        /**
         * The longest a job may run. It is then stopped and recorded as timed_out.
         */
        @WithDefault("2h")
        Duration maxRuntime();

        /**
         * Maximum bytes of output kept per job. Past it the oldest output is dropped and the job says so.
         */
        @WithDefault("16777216")
        long maxOutputBytes();

        /**
         * How long a finished job, and its output, stays listed before it is forgotten.
         */
        @WithDefault("24h")
        Duration retention();
    }

    /**
     * Maximum bytes captured per stream (stdout/stderr).
     */
    @WithDefault("1048576")
    int maxOutputBytes();

    /**
     * Maximum lines returned per stream.
     */
    @WithDefault("5000")
    int maxOutputLines();

    /**
     * Comma-separated list of denied command patterns.
     */
    @WithDefault("sudo *,su *,rm -rf /*,mkfs*,dd if=*,format,shutdown,reboot")
    List<String> denylist();

    /**
     * When true, switches to allowlist mode.
     */
    @WithDefault("false")
    boolean allowlistMode();

    /**
     * Comma-separated list of allowed command patterns.
     */
    @WithDefault("none")
    List<String> allowlist();

    /**
     * Default shell command. Use "auto" to detect from $SHELL.
     */
    @WithDefault("auto")
    String defaultShell();

    /**
     * Whether to append --norc --noprofile to bare shell names.
     */
    @WithDefault("true")
    boolean cleanProfile();

    /**
     * Names of the process environment variables a command may inherit; everything else is withheld,
     * so a command such as {@code env} cannot read the agent's own credentials. A trailing {@code *}
     * makes the entry a prefix match ({@code LC_*}). The workspace env file and
     * {@link #secretEnv()} are added on top of this list.
     */
    @WithDefault("PATH,HOME,USER,LANG,LC_*,TZ,TERM,SHELL,JAVA_HOME,TMPDIR")
    List<String> envAllowlist();

    /**
     * Secrets deliberately handed to commands, keyed by the environment variable name they appear
     * under, for example {@code qlawkus.shell.secret-env."GH_TOKEN"}. Empty by default. Values resolve
     * through normal configuration, so they can come from {@code .env} or from a keystore alias. A
     * blank value is skipped, which lets a distribution wire an entry to an environment variable
     * that may be unset. Every value is redacted from command output and from the audit log, and
     * these properties are never shown or written by the config editor. {@code GH_TOKEN} is always
     * withheld from shell and PTY processes. When configured, it requires run-as and is supplied
     * only to broker-owned GitHub CLI and Git processes; the tokenless clients do not create any
     * credential file under either user's home directory.
     */
    Map<String, Optional<String>> secretEnv();

    /** Git author and committer name, configured as {@code qlawkus.shell.git-name}. */
    Optional<String> gitName();

    /** Git author and committer email, configured as {@code qlawkus.shell.git-email}. */
    Optional<String> gitEmail();

    /**
     * Name of the operating system user every process the agent starts for the model runs as, through
     * {@code sudo -n -u <user>}: shell commands, interactive sessions, skill scripts and stdio MCP
     * servers. Unset by default, so a local install runs commands as the agent's own user. When set,
     * the command gets an environment built from scratch (never the agent's), cannot read the agent's
     * files or environment, and {@code secret-env}, the extra {@code env-allowlist} names and the
     * workspace env file are ignored with one warning that names them. A launcher that fails makes the
     * command fail; it is never run as the agent instead. {@code qlawkus.workspace.restrict-to-workspace}
     * must stay {@code true}, and the user must be neither {@code root} nor the agent's own user. A
     * configured GitHub token also requires run-as so shell commands cannot read it.
     */
    Optional<String> runAs();

    /**
     * Regex patterns for shell prompt detection, in RE2 syntax: no back-references or lookaround, and a
     * pattern that uses them is skipped with a warning.
     */
    Optional<List<String>> prompts();

    /** Limits for finding workspace files by glob. */
    Glob glob();

    /** Limits for searching workspace text. */
    Grep grep();

    /** Shared bounds for local workspace searches; no external binary is required. */
    Search search();

    interface Glob {
        /** Enable the globFiles tool. */
        @WithDefault("true")
        boolean enabled();

        /** Maximum files returned, capped to 5000. */
        @WithDefault("500")
        int maxResults();
    }

    interface Grep {
        /** Enable the grepFiles tool. */
        @WithDefault("true")
        boolean enabled();

        /** Maximum matching lines returned, capped to 1000. */
        @WithDefault("100")
        int maxResults();
    }

    interface Search {
        /** Maximum directory entries visited, capped to 100000. */
        @WithDefault("50000")
        int maxVisitedPaths();

        /** Maximum traversal depth, capped to 128. */
        @WithDefault("64")
        int maxDepth();

        /** Cooperative deadline checked between filesystem operations and lines; capped to 30 seconds. */
        @WithDefault("5s")
        Duration timeout();

        /** Maximum returned characters including limit and skip notices, clamped to 1024–128000. */
        @WithDefault("32000")
        int maxOutputChars();

        /** Maximum bytes read from one text file, capped to 16 MiB. Larger files are skipped. */
        @WithDefault("1048576")
        int maxFileBytes();

        /** Maximum total bytes read per call, including ignore files, capped to 64 MiB. */
        @WithDefault("16777216")
        int maxTotalBytes();

        /** Maximum characters shown from one result line, capped to 10000. */
        @WithDefault("4000")
        int maxLineLength();

        /** Maximum lines of context on each side of a match, capped to 20. */
        @WithDefault("5")
        int maxContextLines();
    }

    /**
     * PTY session configuration.
     */
    PtyConfig pty();

    /**
     * Background jobs: commands the agent starts and reads later instead of waiting for them.
     */
    Jobs jobs();

    /**
     * PTY session settings.
     */
    interface PtyConfig {

        /**
         * Maximum number of concurrent PTY sessions.
         */
        @WithDefault("10")
        int maxSessions();

        /**
         * Idle timeout in minutes before session cleanup.
         */
        @WithDefault("30")
        int idleTimeoutMinutes();

        /**
         * Maximum lines retained in session output buffer.
         */
        @WithDefault("50000")
        int bufferLines();

        /**
         * Default terminal columns for new sessions.
         */
        @WithDefault("120")
        int defaultCols();

        /**
         * Default terminal rows for new sessions.
         */
        @WithDefault("40")
        int defaultRows();
    }
}
