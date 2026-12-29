package dev.omatheusmesmo.qlawkus.egress;

import java.net.URI;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/**
 * The one way out for a request of the agent: it decides and lists in the same step, so no client can be listed without
 * being checked. A client that Quarkus does not build calls it before each request and for each redirect it follows.
 */
@ApplicationScoped
public class EgressGate {

    private final EgressPolicy policy;

    private final EgressLedger ledger;

    @Inject
    public EgressGate(EgressPolicy policy, EgressLedger ledger) {
        this.policy = policy;
        this.ledger = ledger;
    }

    /**
     * Notes a request that is about to leave.
     *
     * @throws EgressRefusedException when the list applies and the host is not on it
     */
    public void pass(EgressRoute route, URI address) {
        check(route, address);
        ledger.record(route, address);
    }

    /**
     * For a client that looks the name up itself: the lookup already tells the name to someone else, so it comes after
     * this and before {@link #pass}.
     *
     * @throws EgressRefusedException when the list applies and the host is not on it
     */
    public void check(EgressRoute route, URI address) {
        Optional<EgressTarget> target = EgressTarget.of(address);
        if (policy.enforced() && target.filter(policy::allows).isEmpty()) {
            ledger.refuse(route, address);
            throw new EgressRefusedException(target);
        }
    }
}
