package dev.omatheusmesmo.qlawkus.activity;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * Configuration for the background activity timeline.
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.activity")
public interface ActivityConfig {

    /**
     * Number of days to retain background activity records before older entries or daily files are
     * automatically pruned. Clamped to 1 to 365 days.
     */
    @WithDefault("14")
    int retentionDays();
}
