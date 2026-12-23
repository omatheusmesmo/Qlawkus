package dev.omatheusmesmo.qlawkus.config;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.startup-thought")
public interface StartupConfig {

    /**
     * Whether the console Overview shows a sentence in which the agent reflects on its state. The sentence is written
     * with one short model call the first time the Overview is opened after a start, and kept until the next start.
     */
    @WithDefault("true")
    boolean enabled();
}
