package dev.omatheusmesmo.qlawkus.heartbeat;

import java.util.Optional;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.heartbeat")
public interface HeartbeatConfig {

    String DEFAULT_PROMPT = "Check for missed or invalid scheduled tasks and whether curated memory is available. "
            + "Tell the owner only if scheduled tasks need attention. Otherwise there is nothing to say.";

    /** Minimum configurable interval in minutes. The hard minimum is one minute. */
    @WithDefault("1")
    @Min(1)
    @Max(HeartbeatSettings.MAX_INTERVAL_MINUTES)
    int minimumIntervalMinutes();

    /** Maximum number of heartbeat turns admitted each UTC day. */
    @WithDefault("48")
    @Min(1)
    @Max(1440)
    int maximumDailyRuns();

    /**
     * Overall deadline for a run, in seconds, including the agent turn and the notification. A turn that
     * uses tools needs more than a single model call, so the default is two minutes (120 seconds).
     */
    @WithDefault("120")
    @Min(1)
    @Max(600)
    int deadlineSeconds();

    /**
     * Longest reply, in characters, that is still dropped when it carries {@code HEARTBEAT_OK}. A longer
     * reply with the token is sent to the owner without it.
     */
    @WithDefault("300")
    @Min(0)
    @Max(2000)
    int ackMaxChars();

    /**
     * What a heartbeat turn may do with nobody watching. {@code matrix} (the default) follows the owner's
     * permission matrix as the owner's own chat does: {@code deny} hides a tool, {@code ask} waits for the
     * owner and {@code allow} runs it, except that a tool that deletes or sends always waits, and
     * {@code qlawkus.approval.tools} and the extensions' own requirements still apply. {@code read-only}
     * makes every tool that is not a read wait, whatever the matrix says, and uses only the class the
     * build gave the tool, so a remote server's own hints never widen what runs unattended. A contributed
     * (MCP) tool that has to wait is queued for the owner like a built-in tool.
     */
    @WithDefault("matrix")
    HeartbeatUnattended unattended();

    /** Enables heartbeat on a new installation. Persisted settings take precedence after bootstrap. */
    @WithDefault("true")
    boolean enabled();

    /** Initial interval in minutes for a new installation. */
    @WithDefault("30")
    @Min(1)
    @Max(HeartbeatSettings.MAX_INTERVAL_MINUTES)
    int intervalMinutes();

    /**
     * Initial owner checklist for a new installation, run as an agent turn on every beat. The default one asks only
     * about scheduled tasks, so it calls the model only when one of them was missed or is invalid.
     */
    @WithDefault(DEFAULT_PROMPT)
    Optional<String> prompt();

    /** Initial notification provider, which must already have an accepted owner conversation. */
    Optional<String> provider();
}
