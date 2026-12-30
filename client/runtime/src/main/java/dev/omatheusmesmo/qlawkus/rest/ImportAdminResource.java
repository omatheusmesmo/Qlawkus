package dev.omatheusmesmo.qlawkus.rest;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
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
import dev.omatheusmesmo.qlawkus.export.ImportRequest;
import dev.omatheusmesmo.qlawkus.export.ImportService;
import io.quarkus.security.Authenticated;
import tools.jackson.databind.json.JsonMapper;

/** Brings what an archive of {@link ExportAdminResource} holds to this agent. */
@Path("/api/admin/import")
@Authenticated
public class ImportAdminResource {

    private static final int MULTI_STATUS = 207;
    private static final String REPLACE = "replace";
    private static final List<String> MODES = List.of("add", REPLACE);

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
    public Response load(InputStream body, @QueryParam("dryRun") boolean dryRun,
            @QueryParam("mode") @DefaultValue("add") String mode, @QueryParam("confirm") String confirm,
            @QueryParam("include") List<String> include) throws IOException {
        Set<String> known = service.onlyWhenAsked();
        if (!known.containsAll(include)) {
            return error(Response.Status.BAD_REQUEST, "include can be: " + String.join(", ", new TreeSet<>(known)));
        }
        if (!MODES.contains(mode)) {
            return error(Response.Status.BAD_REQUEST, "mode can be: " + String.join(", ", MODES));
        }
        ImportRequest request = new ImportRequest(dryRun, mode.equals(REPLACE), confirm, Set.copyOf(include));
        File archive = Files.createTempFile(Files.createDirectories(directory.toPath()), "received", ".zip").toFile();
        try {
            Files.copy(body, archive.toPath(), StandardCopyOption.REPLACE_EXISTING);
            ImportReport report = service.run(archive.toPath(), request);
            return Response.status(report.isComplete() ? Response.Status.OK.getStatusCode() : MULTI_STATUS)
                    .entity(report.document().toString()).build();
        } catch (ImportRefusedException e) {
            return error(Response.Status.BAD_REQUEST, e.getMessage());
        } catch (ImportBusyException e) {
            return error(Response.Status.CONFLICT, e.getMessage());
        } finally {
            Files.deleteIfExists(archive.toPath());
        }
    }

    private static Response error(Response.Status status, String message) {
        return Response.status(status).entity(JsonMapper.shared().createObjectNode().put("error", message).toString())
                .build();
    }
}
