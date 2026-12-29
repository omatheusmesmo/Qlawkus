package dev.omatheusmesmo.qlawkus.egress;

import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Any;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.egress.AgentEgressConfig.Mode;
import dev.omatheusmesmo.qlawkus.sandbox.egress.EgressAllowlist;

/** The hosts the agent itself can send a request to. */
@ApplicationScoped
public class EgressPolicy {

    static final String ALLOW = "qlawkus.egress.allow";

    private final Mode mode;

    private final EgressAllowlist listed;

    private final Iterable<EgressEndpoints> own;

    /**
     * @throws IllegalArgumentException when an entry of the list is not a host
     */
    @Inject
    public EgressPolicy(AgentEgressConfig config, @Any Instance<EgressEndpoints> own) {
        this(config, (Iterable<EgressEndpoints>) own);
    }

    public EgressPolicy(AgentEgressConfig config, Iterable<EgressEndpoints> own) {
        this.mode = config.mode();
        this.listed = EgressAllowlist.of(ALLOW, config.allow().orElse(List.of()));
        this.own = own;
    }

    /** Whether a request that {@link #allows} does not let through is stopped. */
    boolean enforced() {
        return mode == Mode.ENFORCE;
    }

    /** Whether a request like the ones of {@code destination} is let through when the list applies. */
    public boolean allows(EgressLedger.Destination destination) {
        return allows(new EgressTarget(destination.host(), destination.port()));
    }

    /** Whether {@code target} is on the list or is an address of the agent's own configuration. */
    boolean allows(EgressTarget target) {
        return listed.allows(target.host(), target.port()) || isOwn(target);
    }

    private boolean isOwn(EgressTarget target) {
        for (EgressEndpoints module : own) {
            if (module.endpoints().stream().anyMatch(address -> EgressTarget.of(address).filter(target::equals).isPresent())) {
                return true;
            }
        }
        return false;
    }
}
