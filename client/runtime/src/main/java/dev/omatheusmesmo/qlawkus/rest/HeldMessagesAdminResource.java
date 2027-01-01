package dev.omatheusmesmo.qlawkus.rest;

import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.agent.HeldMessages;
import dev.omatheusmesmo.qlawkus.agent.HeldMessagesStatus;
import io.quarkus.security.Authenticated;

/** Counts the messages that wait to be sent, and discards them. A build with no messaging has none. */
@Path("/api/admin/messaging/held")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class HeldMessagesAdminResource {

    private final Instance<HeldMessages> held;

    @Inject
    public HeldMessagesAdminResource(Instance<HeldMessages> held) {
        this.held = held;
    }

    @GET
    public HeldMessagesStatus status() {
        return held.isResolvable() ? held.get().status() : HeldMessagesStatus.NONE;
    }

    @DELETE
    public HeldMessagesStatus discard() {
        if (held.isResolvable()) {
            held.get().discard();
        }
        return status();
    }
}
