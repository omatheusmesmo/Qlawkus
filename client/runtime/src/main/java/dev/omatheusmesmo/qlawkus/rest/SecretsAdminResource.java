package dev.omatheusmesmo.qlawkus.rest;

import java.util.Map;

import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import dev.omatheusmesmo.qlawkus.dto.SetSecretRequest;
import dev.omatheusmesmo.qlawkus.secrets.KeystoreSecretWriter;
import io.quarkus.security.Authenticated;

/**
 * Admin API to onboard secrets into the encrypted keystore without {@code keytool}. Every endpoint is
 * basic-auth gated ({@code @Authenticated}, admin role) and the secret value is never echoed back or
 * logged. A written secret takes effect on the next boot, since config sources are read at startup.
 *
 * <p>
 * A keystore that exists but cannot be unlocked (no configured {@code qlawkus.secrets.keystore-password}
 * and no generated password file beside it) maps to {@code 409 Conflict}, and invalid input to
 * {@code 400 Bad Request}. With no keystore yet, the first write creates one and its password file.
 */
@Path("/api/admin/secrets")
@Authenticated
public class SecretsAdminResource {

    private final KeystoreSecretWriter writer;

    @Inject
    public SecretsAdminResource(KeystoreSecretWriter writer) {
        this.writer = writer;
    }

    @GET
    public Response list() {
        return Response.ok(Map.of("aliases", writer.aliases())).build();
    }

    @PUT
    @Consumes(MediaType.APPLICATION_JSON)
    public Response set(@Valid SetSecretRequest request) {
        writer.setSecret(request.alias(), request.value());
        return Response.noContent().build();
    }

    @DELETE
    public Response delete(@QueryParam("alias") String alias) {
        if (alias == null || alias.isBlank()) {
            return error(Response.Status.BAD_REQUEST, "Specify the alias to delete");
        }
        return writer.deleteSecret(alias)
                ? Response.noContent().build()
                : Response.status(Response.Status.NOT_FOUND).build();
    }

    @ServerExceptionMapper
    public Response keystoreLocked(IllegalStateException failure) {
        return error(Response.Status.CONFLICT, failure.getMessage());
    }

    @ServerExceptionMapper
    public Response invalidSecretInput(IllegalArgumentException failure) {
        return error(Response.Status.BAD_REQUEST, failure.getMessage());
    }

    private static Response error(Response.Status status, String message) {
        return Response.status(status).entity(Map.of("error", message)).build();
    }
}
