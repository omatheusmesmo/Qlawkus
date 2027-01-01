package dev.omatheusmesmo.qlawkus.rest;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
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

import org.jboss.resteasy.reactive.RestForm;
import org.jboss.resteasy.reactive.multipart.FileUpload;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.export.ArchiveCipher;
import dev.omatheusmesmo.qlawkus.export.ForeignImportService;
import dev.omatheusmesmo.qlawkus.export.ForeignResult;
import dev.omatheusmesmo.qlawkus.export.ForeignSelection;
import dev.omatheusmesmo.qlawkus.export.ImportBusyException;
import dev.omatheusmesmo.qlawkus.export.ImportRefusedException;
import dev.omatheusmesmo.qlawkus.export.ImportReport;
import dev.omatheusmesmo.qlawkus.export.ImportRequest;
import dev.omatheusmesmo.qlawkus.export.ImportService;
import io.quarkus.security.Authenticated;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Brings what an archive of {@link ExportAdminResource}, or the files of another agent, hold to this agent. */
@Path("/api/admin/import")
@Authenticated
public class ImportAdminResource {

    private static final int MULTI_STATUS = 207;
    private static final String REPLACE = "replace";
    private static final List<String> MODES = List.of("add", REPLACE);

    private final ImportService service;
    private final ForeignImportService foreign;
    private final File directory;

    @Inject
    public ImportAdminResource(ImportService service, ForeignImportService foreign, AgentConfig config) {
        this.service = service;
        this.foreign = foreign;
        this.directory = new File(config.state().root(), ImportService.DIRECTORY);
    }

    @POST
    @Consumes("application/zip")
    @Produces(MediaType.APPLICATION_JSON)
    public Response load(InputStream body, @QueryParam("dryRun") boolean dryRun,
            @QueryParam("mode") @DefaultValue("add") String mode, @QueryParam("confirm") String confirm,
            @QueryParam("include") List<String> include) throws IOException {
        return requested(dryRun, mode, confirm, include, request -> received(body, archive -> run(archive, request)));
    }

    /** An encrypted archive, with its passphrase in the body. An empty passphrase takes a plain archive. */
    @POST
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    public Response loadWithPassphrase(@RestForm("archive") FileUpload archive, @RestForm("passphrase") String passphrase,
            @QueryParam("dryRun") boolean dryRun, @QueryParam("mode") @DefaultValue("add") String mode,
            @QueryParam("confirm") String confirm, @QueryParam("include") List<String> include) throws IOException {
        if (archive == null) {
            return error(Response.Status.BAD_REQUEST, "Send the archive as a file.");
        }
        File uploaded = archive.uploadedFile().toFile();
        return requested(dryRun, mode, confirm, include, request -> reported(
                () -> passphrase == null || passphrase.isEmpty() ? run(uploaded, request)
                        : decrypted(uploaded, passphrase.toCharArray(), request)));
    }

    private interface Requested {
        Response run(ImportRequest request) throws IOException;
    }

    private Response requested(boolean dryRun, String mode, String confirm, List<String> include, Requested work)
            throws IOException {
        Set<String> known = service.onlyWhenAsked();
        if (!known.containsAll(include)) {
            return error(Response.Status.BAD_REQUEST, "include can be: " + String.join(", ", new TreeSet<>(known)));
        }
        if (!MODES.contains(mode)) {
            return error(Response.Status.BAD_REQUEST, "mode can be: " + String.join(", ", MODES));
        }
        return work.run(new ImportRequest(dryRun, mode.equals(REPLACE), confirm, Set.copyOf(include)));
    }

    private Response run(File archive, ImportRequest request) throws IOException {
        ImportReport report = service.run(archive.toPath(), request);
        return answer(report.isComplete(), report.document());
    }

    private Response decrypted(File archive, char[] passphrase, ImportRequest request) throws IOException {
        File plain = temporary("decrypted");
        try {
            ArchiveCipher.decrypt(archive.toPath(), passphrase, plain.toPath());
            return run(plain, request);
        } finally {
            Arrays.fill(passphrase, '\0');
            Files.deleteIfExists(plain.toPath());
        }
    }

    private File temporary(String prefix) throws IOException {
        return Files.createTempFile(Files.createDirectories(directory.toPath()), prefix, ".zip").toFile();
    }

    /** What the archive of another agent holds, for the owner to pick from. Writes nothing. */
    @POST
    @Path("/foreign/preview")
    @Consumes("application/zip")
    @Produces(MediaType.APPLICATION_JSON)
    public Response preview(InputStream body) throws IOException {
        return received(body, archive -> answer(true, foreign.preview(archive.toPath()).document()));
    }

    /** Both are files, because a selection can be longer than a field of a form may be. */
    @POST
    @Path("/foreign")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    public Response loadForeign(@RestForm("archive") FileUpload archive, @RestForm("selection") FileUpload selection)
            throws IOException {
        if (archive == null || selection == null) {
            return error(Response.Status.BAD_REQUEST, "Send the archive and the selection, each one as a file.");
        }
        return reported(() -> {
            ForeignResult result = foreign.load(archive.uploadedFile(),
                    ForeignSelection.of(Files.readString(selection.uploadedFile())));
            return answer(result.isComplete(), result.document());
        });
    }

    private interface Import {
        Response run() throws IOException;
    }

    private interface ArchiveImport {
        Response run(File archive) throws IOException;
    }

    private Response received(InputStream body, ArchiveImport work) throws IOException {
        File archive = temporary("received");
        try {
            Files.copy(body, archive.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return reported(() -> work.run(archive));
        } finally {
            Files.deleteIfExists(archive.toPath());
        }
    }

    private static Response reported(Import work) throws IOException {
        try {
            return work.run();
        } catch (ImportRefusedException e) {
            return error(Response.Status.BAD_REQUEST, e.getMessage());
        } catch (ImportBusyException e) {
            return error(Response.Status.CONFLICT, e.getMessage());
        }
    }

    private static Response answer(boolean complete, ObjectNode document) {
        return Response.status(complete ? Response.Status.OK.getStatusCode() : MULTI_STATUS).entity(document.toString())
                .build();
    }

    private static Response error(Response.Status status, String message) {
        return Response.status(status).entity(JsonMapper.shared().createObjectNode().put("error", message).toString())
                .build();
    }
}
