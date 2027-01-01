package dev.omatheusmesmo.qlawkus.rest;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.inject.Inject;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.sse.OutboundSseEvent;
import jakarta.ws.rs.sse.Sse;

import dev.omatheusmesmo.qlawkus.dto.SessionInfo;
import dev.omatheusmesmo.qlawkus.dto.WatchedSessionOutput;
import dev.omatheusmesmo.qlawkus.tool.shell.PtySessionManager;
import io.quarkus.security.Authenticated;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Read-only owner view of interactive terminal sessions and their live server-sent event output.
 * Lines are redacted through {@link PtySessionManager#watch(String, int)}, which masks configured
 * and planted secrets without moving the session's idle clock or clearing its prompt flag.
 */
@Path("/api/admin/terminals")
@Authenticated
public class TerminalsAdminResource {

    private static final Duration POLL_INTERVAL = Duration.ofMillis(250);
    private static final String RUNNING = "running";
    private static final String GONE = "gone";
    private static final String EVENT_TRUNCATED = "truncated";
    private static final String EVENT_OUTPUT = "output";
    private static final String EVENT_END = "end";

    private final PtySessionManager sessions;
    private final ObjectMapper json;

    @Inject
    public TerminalsAdminResource(PtySessionManager sessions, ObjectMapper json) {
        this.sessions = sessions;
        this.json = json;
    }

    @GET
    public List<SessionInfo> list() {
        return sessions.listSessions();
    }

    @GET
    @Path("{id}/stream")
    @Produces(MediaType.SERVER_SENT_EVENTS)
    public Multi<OutboundSseEvent> stream(
            @PathParam("id") String id,
            @QueryParam("offset") @DefaultValue("0") int offset,
            @Context Sse sse) {
        int startOffset = Math.max(0, offset);
        try {
            sessions.watch(id, startOffset);
        } catch (IllegalArgumentException missing) {
            throw new WebApplicationException(Response.status(Response.Status.NOT_FOUND)
                    .type(MediaType.APPLICATION_JSON)
                    .entity(Map.of("error", "No terminal session with id: " + id))
                    .build());
        }
        return stream(sessions, id, startOffset, POLL_INTERVAL, sse, json);
    }

    static Multi<OutboundSseEvent> stream(
            PtySessionManager sessions,
            String id,
            int initialOffset,
            Duration pollInterval,
            Sse sse,
            ObjectMapper json) {
        AtomicInteger offset = new AtomicInteger(Math.max(0, initialOffset));
        AtomicBoolean stop = new AtomicBoolean(false);
        return Multi.createBy().concatenating().streams(
                Multi.createFrom().item(0L),
                Multi.createFrom().ticks().every(pollInterval).onOverflow().drop())
                .emitOn(Infrastructure.getDefaultWorkerPool())
                .onItem().transform(ignored -> stop.get() ? PollResult.done() : poll(sessions, id, offset, sse, json))
                .select().first(result -> !stop.getAndSet(result.finished()))
                .onItem().transformToIterable(PollResult::events);
    }

    /** Ends only on a read with no new line, because the last output can arrive after the process has exited. */
    private static PollResult poll(
            PtySessionManager sessions,
            String id,
            AtomicInteger offset,
            Sse sse,
            ObjectMapper json) {
        WatchedSessionOutput watched;
        try {
            watched = sessions.watch(id, offset.get());
        } catch (IllegalArgumentException gone) {
            return new PollResult(List.of(endEvent(sse, json, GONE)), true);
        }

        List<OutboundSseEvent> events = new ArrayList<>();
        if (watched.droppedLines() > 0) {
            ObjectNode payload = json.createObjectNode();
            payload.put("droppedLines", watched.droppedLines());
            events.add(named(sse, EVENT_TRUNCATED, payload));
        }
        if (!watched.lines().isEmpty()) {
            ObjectNode payload = json.createObjectNode();
            ArrayNode lines = payload.putArray("lines");
            for (String line : watched.lines()) {
                lines.add(line);
            }
            payload.put("nextOffset", watched.nextOffset());
            events.add(named(sse, EVENT_OUTPUT, payload));
        }
        offset.set(watched.nextOffset());

        boolean finished = !RUNNING.equals(watched.status()) && watched.lines().isEmpty();
        if (finished) {
            events.add(endEvent(sse, json, watched.status()));
        }
        return new PollResult(events, finished);
    }

    private static OutboundSseEvent endEvent(Sse sse, ObjectMapper json, String status) {
        ObjectNode payload = json.createObjectNode();
        payload.put("status", status);
        return named(sse, EVENT_END, payload);
    }

    private static OutboundSseEvent named(Sse sse, String name, ObjectNode payload) {
        return sse.newEventBuilder()
                .name(name)
                .mediaType(MediaType.APPLICATION_JSON_TYPE)
                .data(payload.toString())
                .build();
    }

    private record PollResult(List<OutboundSseEvent> events, boolean finished) {
        static PollResult done() {
            return new PollResult(List.of(), true);
        }
    }
}
