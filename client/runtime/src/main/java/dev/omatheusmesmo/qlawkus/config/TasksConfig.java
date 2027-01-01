package dev.omatheusmesmo.qlawkus.config;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.tasks")
public interface TasksConfig {

    /**
     * How many times a day one recurring task may run. A firing past the limit is skipped, and the count starts again at
     * midnight in {@code qlawkus.agent.timezone}. 0 means no limit.
     */
    @WithDefault("24")
    int maxRunsPerDay();

    /**
     * After how many failed runs in a row a recurring task is paused until the owner resumes it. 0 means never.
     */
    @WithDefault("3")
    int pauseAfterFailures();
}
