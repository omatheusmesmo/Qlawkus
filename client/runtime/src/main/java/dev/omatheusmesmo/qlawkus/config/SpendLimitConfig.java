package dev.omatheusmesmo.qlawkus.config;

import java.math.BigDecimal;
import java.util.Optional;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/** How much the model calls may cost, from the prices in {@link CostConfig}. Limits set in the console win over these. */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.cost.limit")
public interface SpendLimitConfig {

    /**
     * The most the model calls of one day may cost, in {@code qlawkus.cost.currency}. The day is the one of
     * {@code qlawkus.agent.timezone}. Unset means no limit. It needs {@code qlawkus.cost.enabled} and a price.
     */
    Optional<BigDecimal> perDay();

    /** The most the model calls of one calendar month may cost. Unset means no limit. */
    Optional<BigDecimal> perMonth();

    /** The part of a limit at which the owner gets a warning, once per day or month. */
    @WithDefault("0.8")
    BigDecimal warnAt();

    /**
     * The part of a limit at which background work stops: scheduled tasks, routines, the heartbeat, crews and the work on
     * memory and skills. The rest is kept for the chats of the owner.
     */
    @WithDefault("0.9")
    BigDecimal backgroundStopAt();

    /** What happens when a limit is reached: {@code block} refuses model calls, {@code warn-only} only sends the notices. */
    @WithDefault("block")
    Action onLimit();

    enum Action {
        BLOCK,
        WARN_ONLY
    }
}
