package dev.omatheusmesmo.qlawkus.rest;

import java.io.IOException;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import dev.omatheusmesmo.qlawkus.compose.CompositionAdminService;
import dev.omatheusmesmo.qlawkus.compose.RedeployHistoryService;
import dev.omatheusmesmo.qlawkus.composition.InvalidManifestException;
import dev.omatheusmesmo.qlawkus.dto.CompositionState;
import dev.omatheusmesmo.qlawkus.dto.RedeployHistory;
import dev.omatheusmesmo.qlawkus.dto.RedeployReport;
import io.quarkus.security.Authenticated;

/**
 * Admin control plane for the composition manifest: stage a new {@code agent.yml} for the next
 * rebuild and read what is active/staged. The endpoint never builds - it only records intent, which
 * an external builder acts on. That keeps it safe by construction: authenticated, and unable to
 * execute anything beyond writing a validated manifest.
 *
 * <p>
 * The same surface records each run the redeploy loop reports back, so a failed redeploy is
 * readable here, not only through metrics.
 */
@Path("/api/admin/composition")
@Authenticated
public class CompositionAdminResource {

    private final CompositionAdminService service;
    private final RedeployHistoryService redeploys;

    @Inject
    public CompositionAdminResource(CompositionAdminService service, RedeployHistoryService redeploys) {
        this.service = service;
        this.redeploys = redeploys;
    }

    @POST
    @Path("/manifest")
    @Consumes({ MediaType.TEXT_PLAIN, "application/yaml", "application/x-yaml" })
    public Response stage(String yaml) throws IOException {
        if (yaml == null || yaml.isBlank()) {
            return badRequest("request body must be an agent.yml document");
        }
        service.stage(yaml);
        return Response.ok(service.currentState()).build();
    }

    @GET
    public CompositionState state() throws IOException {
        return service.currentState();
    }

    @DELETE
    @Path("/manifest")
    public Response discard() throws IOException {
        return service.discardStaged()
                ? Response.noContent().build()
                : Response.status(Response.Status.NOT_FOUND)
                        .entity(Map.of("error", "no staged manifest to discard"))
                        .build();
    }

    /**
     * Records one run reported by the external redeploy loop. It stores the validated record and
     * nothing else: no field is interpreted as an instruction, so this cannot become a way to make the
     * app do something.
     */
    @POST
    @Path("/redeploys")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response recordRedeploy(@Valid RedeployReport report) throws IOException {
        return Response.status(Response.Status.CREATED).entity(redeploys.record(report)).build();
    }

    @GET
    @Path("/redeploys")
    public RedeployHistory redeploys() {
        return redeploys.history();
    }

    @ServerExceptionMapper
    public Response invalidManifest(InvalidManifestException failure) {
        return badRequest(failure.getMessage());
    }

    private static Response badRequest(String message) {
        return Response.status(Response.Status.BAD_REQUEST)
                .entity(Map.of("error", message))
                .build();
    }
}
