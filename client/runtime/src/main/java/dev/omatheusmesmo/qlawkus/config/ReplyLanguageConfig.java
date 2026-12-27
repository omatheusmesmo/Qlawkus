package dev.omatheusmesmo.qlawkus.config;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/** Shared model-assisted language selection for all interactive entry points. */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.reply-language")
public interface ReplyLanguageConfig {
    /**
     * Ask the already registered chat model to select the reply language of a voice turn, and of a written one only
     * when the language detector is not sure of it and something needs its code, such as an approval card. Its existing
     * provider/fallback chain is reused.
     * Disabled distributions rely on the shared prompt policy; the reference app enables it.
     */
    @WithDefault("false")
    boolean enabled();
}
