package dev.omatheusmesmo.qlawkus.rest;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.inject.Inject;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;

import dev.omatheusmesmo.qlawkus.export.ExportService;
import io.quarkus.security.Authenticated;

/** Hands the owner the state of the agent as one zip, without secrets and without vectors. */
@Path("/api/admin/export")
@Authenticated
public class ExportAdminResource {

    private final ExportService export;

    @Inject
    public ExportAdminResource(ExportService export) {
        this.export = export;
    }

    @GET
    public Response export(@QueryParam("include") List<String> include) {
        Set<String> known = export.onlyWhenAsked();
        if (!known.containsAll(include)) {
            return Response.status(Response.Status.BAD_REQUEST).type("application/json")
                    .entity(Map.of("error", "include can be: " + String.join(", ", known))).build();
        }
        StreamingOutput archive = out -> export.write(out, include);
        return Response.ok(archive, "application/zip")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"qlawkus-" + LocalDate.now() + ".zip\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }
}
