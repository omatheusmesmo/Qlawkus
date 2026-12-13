package dev.omatheusmesmo.qlawkus.config;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * Settings for the agent's self-diagnostics tool.
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.diagnostics")
public interface DiagnosticsConfig {

    /**
     * Whether to offer the {@code checkMyHealth} diagnostics tool to the model so it can read the live
     * subsystem report and remediation actions instead of guessing.
     */
    @WithDefault("true")
    boolean toolEnabled();
}
