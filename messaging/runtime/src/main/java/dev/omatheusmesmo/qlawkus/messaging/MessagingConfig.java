package dev.omatheusmesmo.qlawkus.messaging;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

import dev.omatheusmesmo.qlawkus.agent.ToolProgress;
import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.messaging")
public interface MessagingConfig {

    /**
     * Per-provider configuration keyed by provider ID (e.g. telegram, discord).
     */
    Map<String, ProviderConfig> provider();

    /**
     * Longest a workflow result, such as a crew's completion notice, waits for its provider to be ready
     * before it is sent anyway. It only matters right after startup, while an adapter is still connecting.
     */
    @WithDefault("60s")
    Duration providerReadyWait();

    /**
     * Hours in which messages the agent sends by itself wait.
     */
    QuietHoursConfig quietHours();

    /**
     * Limit of the messages the agent sends by itself.
     */
    ProactiveConfig proactive();

    /**
     * Tool activity shown in a status message while a turn runs.
     */
    ToolProgressConfig toolProgress();

    /**
     * Quiet hours. They are off until both times are given.
     */
    interface QuietHoursConfig {

        /**
         * When the quiet hours start, as {@code HH:mm} in {@code qlawkus.agent.timezone}, such as {@code 22:00}. Results
         * of scheduled tasks, routines and heartbeat alerts are kept from then on.
         */
        Optional<String> start();

        /**
         * When the quiet hours end and the kept messages are sent, as {@code HH:mm}. A time before the start is on the
         * next day.
         */
        Optional<String> end();
    }

    /**
     * Limit of the messages nobody asked for in the chat they arrive in.
     */
    interface ProactiveConfig {

        /**
         * Most messages the agent sends by itself to one chat in one period. The next ones wait for a free place, and one
         * notice says how many wait. {@code 0} turns the limit off.
         */
        @WithDefault("20")
        int limit();

        /**
         * The period of the limit.
         */
        @WithDefault("1h")
        Duration period();

        /**
         * Most messages that wait for one chat. When more arrive, the oldest of the origin that sent most are dropped.
         */
        @WithDefault("50")
        int heldMax();
    }

    /**
     * Tool-progress settings. {@code /verbose} changes the mode of one chat in memory only.
     */
    interface ToolProgressConfig {

        /**
         * What each chat sees of a tool call: {@code off} shows nothing, {@code status} the tool name
         * and duration, {@code preview} adds the start of its arguments, {@code verbose} a longer part.
         */
        @WithDefault("preview")
        ToolProgress mode();

        /**
         * What replaces the status message when the reply arrives: {@code summary} edits it to one
         * line such as "7 tools, 4.2s", {@code delete} removes it.
         */
        @WithDefault("summary")
        String onComplete();

        /**
         * Lines kept in the status message; older calls scroll off and a count of them remains.
         */
        @WithDefault("6")
        int maxLines();
    }

    /**
     * Configuration for a single messaging provider.
     */
    interface ProviderConfig {

        /**
         * Whether this provider is active. Defaults to true.
         */
        @WithDefault("true")
        boolean enabled();
    }
}
