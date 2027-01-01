package dev.omatheusmesmo.qlawkus.rest;

import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.FormParam;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.Response.Status;

import dev.omatheusmesmo.qlawkus.usage.SpendGate;
import dev.omatheusmesmo.qlawkus.usage.SpendLimits;
import io.quarkus.runtime.annotations.RegisterForReflection;
import io.quarkus.security.Authenticated;

/** The spending limits: where they stand, and the owner changing them. The model has no route here. */
@Path("/api/admin/usage/limits")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
public class SpendLimitAdminResource {

    private final SpendGate spending;

    @Inject
    public SpendLimitAdminResource(SpendGate spending) {
        this.spending = spending;
    }

    /** Both limits are replaced. One that is missing or empty is no limit. */
    @RegisterForReflection
    public record Change(String perDay, String perMonth) {
    }

    @GET
    public Response status() {
        return Response.ok(spending.status()).build();
    }

    @PUT
    @Consumes(MediaType.APPLICATION_JSON)
    public Response change(Change change) {
        return change == null ? refused(Status.BAD_REQUEST, "Send perDay and perMonth.")
                : change(change.perDay(), change.perMonth());
    }

    @PUT
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    public Response change(@FormParam("perDay") String perDay, @FormParam("perMonth") String perMonth) {
        if (!spending.status().possible()) {
            return refused(Status.CONFLICT, "A limit needs qlawkus.cost.enabled=true and a price in qlawkus.cost.");
        }
        try {
            spending.change(new SpendLimits(amount(perDay), amount(perMonth)));
            return status();
        } catch (NumberFormatException e) {
            return refused(Status.BAD_REQUEST, "A limit is a number such as 5 or 2.50.");
        } catch (IllegalArgumentException e) {
            return refused(Status.BAD_REQUEST, e.getMessage());
        } catch (UncheckedIOException e) {
            return refused(Status.SERVICE_UNAVAILABLE, "The limits could not be saved, so nothing changed.");
        }
    }

    /** Goes back to the limits of the configuration. */
    @DELETE
    public Response reset() {
        try {
            spending.reset();
            return status();
        } catch (UncheckedIOException e) {
            return refused(Status.SERVICE_UNAVAILABLE, "The limits could not be saved, so nothing changed.");
        }
    }

    private static BigDecimal amount(String text) {
        return text == null || text.isBlank() ? null : new BigDecimal(text.strip());
    }

    private static Response refused(Status status, String reason) {
        return Response.status(status).entity(Map.of("error", reason)).build();
    }
}
