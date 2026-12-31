package dev.omatheusmesmo.qlawkus.rest;

import java.time.ZoneId;
import java.util.Map;
import java.util.function.Function;

import jakarta.inject.Inject;
import jakarta.ws.rs.BeanParam;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.StreamingOutput;

import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.transcript.TranscriptArchive;
import dev.omatheusmesmo.qlawkus.transcript.TranscriptExport;
import dev.omatheusmesmo.qlawkus.transcript.TranscriptQuery;
import io.quarkus.security.Authenticated;

/** Lets the owner search and take away past conversations without asking the agent. */
@Path("/api/admin/memory/transcripts")
@Authenticated
public class TranscriptAdminResource {

    private final TranscriptArchive archive;
    private final TranscriptExport export;
    private final ZoneId defaultZone;

    @Inject
    public TranscriptAdminResource(TranscriptArchive archive, TranscriptExport export, AgentConfig config) {
        this.archive = archive;
        this.export = export;
        this.defaultZone = ZoneId.of(config.timezone());
    }

    /** The part of a request that says which messages are wanted. */
    public record Wanted(@QueryParam("q") String text, @QueryParam("from") String from, @QueryParam("to") String to,
            @QueryParam("zone") String zone, @QueryParam("session") String session, @QueryParam("role") String role) {
    }

    @GET
    @Produces(MediaType.APPLICATION_JSON)
    public Response search(@BeanParam Wanted wanted,
            @QueryParam("limit") @DefaultValue("" + TranscriptArchive.DEFAULT_LIMIT) int limit,
            @QueryParam("cursor") String cursor) {
        return answer(wanted, query -> Response.ok(archive.search(query, limit, cursor)));
    }

    @GET
    @Path("/export")
    public Response export(@BeanParam Wanted wanted) {
        return answer(wanted, query -> {
            export.check(query);
            StreamingOutput document = out -> export.write(query, out);
            return Response.ok(document, "text/markdown;charset=UTF-8").header(HttpHeaders.CONTENT_DISPOSITION,
                    "attachment; filename=\"conversations-" + query.from() + "-to-" + query.to() + ".md\"");
        });
    }

    private Response answer(Wanted wanted, Function<TranscriptQuery, Response.ResponseBuilder> found) {
        try {
            return found.apply(TranscriptQuery.of(wanted.text(), wanted.from(), wanted.to(), wanted.zone(), defaultZone,
                    wanted.session(), wanted.role())).header(HttpHeaders.CACHE_CONTROL, "no-store").build();
        } catch (IllegalArgumentException refused) {
            return Response.status(Response.Status.BAD_REQUEST).type(MediaType.APPLICATION_JSON)
                    .entity(Map.of("error", refused.getMessage())).build();
        }
    }
}
