package dev.omatheusmesmo.qlawkus.config;

import java.util.Optional;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * Brand tokens shared by the chat platforms and the console. Each key has a default, so a distribution
 * changes the look by setting only the keys it wants. Colours are written as {@code #RRGGBB} and are checked
 * when the agent starts.
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.brand")
public interface BrandConfig {

    /**
     * Display name the agent shows on platforms that let a bot set its own name.
     */
    @WithDefault("Qlawkus")
    String name();

    /**
     * Accent colour as {@code #RRGGBB}: the console accent, the container accent of chat cards and the
     * Slack attachment colour. The console stylesheet must carry the same value.
     */
    @WithDefault("#F5821F")
    String accent();

    /**
     * Colour as {@code #RRGGBB} for done states.
     */
    @WithDefault("#43A35F")
    String positive();

    /**
     * Colour as {@code #RRGGBB} for needs-you and failure states.
     */
    @WithDefault("#C0392B")
    String attention();

    /**
     * Avatar as a file path or a URL. Unset means the bundled {@code qlawkus-avatar.png} (512 px).
     */
    Optional<String> avatar();

    /**
     * One short line describing the agent, for platform descriptions such as the Telegram short description.
     */
    @WithDefault("Your own agent, on your own machine.")
    String tagline();
}
