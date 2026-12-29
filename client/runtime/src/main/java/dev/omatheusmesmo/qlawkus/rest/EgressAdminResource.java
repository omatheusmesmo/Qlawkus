package dev.omatheusmesmo.qlawkus.rest;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.dto.EgressView;
import dev.omatheusmesmo.qlawkus.egress.EgressLedger;
import dev.omatheusmesmo.qlawkus.egress.EgressPolicy;
import io.quarkus.security.Authenticated;

/** The hosts the agent itself sent requests to since it started, and the ones it was kept from. No tool reaches it. */
@Path("/api/admin/egress")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class EgressAdminResource {

    private final EgressLedger ledger;

    private final EgressPolicy policy;

    @Inject
    public EgressAdminResource(EgressLedger ledger, EgressPolicy policy) {
        this.ledger = ledger;
        this.policy = policy;
    }

    @GET
    public EgressView view() {
        return EgressView.of(ledger, policy);
    }
}
