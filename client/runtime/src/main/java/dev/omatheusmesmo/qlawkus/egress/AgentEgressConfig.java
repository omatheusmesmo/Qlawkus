package dev.omatheusmesmo.qlawkus.egress;

import java.util.List;
import java.util.Optional;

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
     * until the next start, for the owner to read. `enforce` also refuses a request to a host that is neither in
     * `qlawkus.egress.allow` nor an address of the configuration, such as the model provider. `off` keeps nothing.
     */
    @WithDefault("report")
    Mode mode();

    /**
     * The hosts the agent can reach with `qlawkus.egress.mode=enforce`, on ports 80 and 443, besides the ones it is
     * configured to use. `*.example.com` stands for every name below `example.com` and not for `example.com` itself.
     * Add `:port` for another port.
     */
    Optional<List<String>> allow();

    enum Mode {
        /** Nothing is kept. */
        OFF,
        /** Every request goes through and its host is listed. */
        REPORT,
        /** As in REPORT, and a request to any other host is refused. */
        ENFORCE
    }
}
