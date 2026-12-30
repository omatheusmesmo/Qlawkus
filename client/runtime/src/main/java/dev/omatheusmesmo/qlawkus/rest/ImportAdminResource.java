package dev.omatheusmesmo.qlawkus.rest;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.export.ImportBusyException;
import dev.omatheusmesmo.qlawkus.export.ImportRefusedException;
import dev.omatheusmesmo.qlawkus.export.ImportReport;
import dev.omatheusmesmo.qlawkus.export.ImportService;
import io.quarkus.security.Authenticated;
import tools.jackson.databind.json.JsonMapper;

/** Adds what an archive of {@link ExportAdminResource} holds to this agent. */
@Path("/api/admin/import")
@Authenticated
public class ImportAdminResource {

    private static final int MULTI_STATUS = 207;

    private final ImportService service;
    private final File directory;

    @Inject
    public ImportAdminResource(ImportService service, AgentConfig config) {
        this.service = service;
        this.directory = new File(config.state().root(), ImportService.DIRECTORY);
    }

    @POST
    @Consumes("application/zip")
    @Produces(MediaType.APPLICATION_JSON)
    public Response load(InputStream body, @QueryParam("dryRun") boolean dryRun) throws IOException {
        File archive = Files.createTempFile(Files.createDirectories(directory.toPath()), "received", ".zip").toFile();
        try {
            Files.copy(body, archive.toPath(), StandardCopyOption.REPLACE_EXISTING);
            ImportReport report = service.run(archive.toPath(), dryRun);
            return Response.status(report.isComplete() ? Response.Status.OK.getStatusCode() : MULTI_STATUS)
                    .entity(report.document().toString()).build();
        } catch (ImportRefusedException e) {
            return error(Response.Status.BAD_REQUEST, e);
        } catch (ImportBusyException e) {
            return error(Response.Status.CONFLICT, e);
        } finally {
            Files.deleteIfExists(archive.toPath());
        }
    }

    private static Response error(Response.Status status, RuntimeException e) {
        return Response.status(status).entity(JsonMapper.shared().createObjectNode().put("error", e.getMessage()).toString())
                .build();
    }
}
