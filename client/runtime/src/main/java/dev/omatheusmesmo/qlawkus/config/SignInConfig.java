package dev.omatheusmesmo.qlawkus.config;

import java.time.Duration;

import io.quarkus.runtime.annotations.ConfigDocDefault;
import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * How many wrong passwords one client address may send, on the console form and over HTTP Basic together. The defaults
 * read the names these settings had up to 0.11.3, when only the form had a limit.
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.sign-in")
public interface SignInConfig {

    /**
     * Failed sign-ins allowed per client address within the window. Further attempts are answered with {@code 429},
     * without checking the password.
     */
    @WithDefault("${qlawkus.console.login.max-attempts:5}")
    @ConfigDocDefault("5")
    int maxAttempts();

    /**
     * How long failed sign-ins count, from the first one.
     */
    @WithDefault("${qlawkus.console.login.window:5M}")
    @ConfigDocDefault("5M")
    Duration window();
}
