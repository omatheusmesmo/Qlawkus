package dev.omatheusmesmo.qlawkus.guard.canary;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/** Runtime configuration for the planted secret that shows when something tries to send private data out. */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.guard.canary")
public interface CanaryConfig {

    /**
     * Whether to plant a fake secret where someone looking for credentials would find it, and to refuse every tool call
     * and messaging reply that carries it. The secret opens nothing. When it shows up on a way out, something the agent
     * read is steering it, and you get a notice.
     */
    @WithDefault("true")
    boolean enabled();
}
