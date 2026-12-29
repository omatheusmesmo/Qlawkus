package dev.omatheusmesmo.qlawkus.egress;

import io.quarkus.runtime.annotations.ConfigPhase;
import io.quarkus.runtime.annotations.ConfigRoot;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;

/**
 * The requests the agent itself sends, such as those to the model provider. What commands reach is
 * {@code qlawkus.sandbox.egress}.
 */
@ConfigRoot(phase = ConfigPhase.RUN_TIME)
@ConfigMapping(prefix = "qlawkus.egress")
public interface AgentEgressConfig {

    /**
     * What happens to a request of the agent. `report` lets every request through and keeps the hosts in memory
     * until the next start, for the owner to read. `off` keeps nothing.
     */
    @WithDefault("report")
    Mode mode();

    enum Mode {
        /** Nothing is kept. */
        OFF,
        /** Every request goes through and its host is listed. */
        REPORT
    }
}
