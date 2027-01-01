package dev.omatheusmesmo.qlawkus.rest;

import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;

import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;

import org.jboss.resteasy.reactive.RestForm;

import dev.omatheusmesmo.qlawkus.export.ArchiveCipher;
import dev.omatheusmesmo.qlawkus.export.ExportService;
import io.quarkus.security.Authenticated;

/** Hands the owner the state of the agent as one zip, without secrets and without vectors, encrypted if asked. */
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
        return archive(include, new char[0]);
    }

    /** The passphrase comes in the body, because a URL ends up in access logs and in the history of a browser. */
    @POST
    @Consumes(MediaType.APPLICATION_FORM_URLENCODED)
    public Response exportEncrypted(@RestForm("passphrase") String passphrase, @RestForm("include") List<String> include) {
        return archive(include, passphrase == null ? new char[0] : passphrase.toCharArray());
    }

    private Response archive(List<String> include, char[] passphrase) {
        Set<String> known = export.onlyWhenAsked();
        if (!known.containsAll(include)) {
            return Response.status(Response.Status.BAD_REQUEST).type("application/json")
                    .entity(Map.of("error", "include can be: " + String.join(", ", known))).build();
        }
        boolean encrypted = passphrase.length > 0;
        StreamingOutput archive = encrypted ? out -> sealed(out, passphrase, include) : out -> export.write(out, include);
        String name = "qlawkus-" + LocalDate.now() + (encrypted ? ".zip.age" : ".zip");
        return Response.ok(archive, encrypted ? MediaType.APPLICATION_OCTET_STREAM : "application/zip")
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    private void sealed(OutputStream out, char[] passphrase, List<String> include) throws IOException {
        try {
            ArchiveCipher.encrypt(out, passphrase, content -> export.write(content, include));
        } finally {
            Arrays.fill(passphrase, '\0');
        }
    }
}
