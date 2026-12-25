package dev.omatheusmesmo.qlawkus.it.terminal;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import jakarta.inject.Inject;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.dto.SessionInfo;
import dev.omatheusmesmo.qlawkus.dto.SessionOutput;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.shell.InteractiveShellTool;
import dev.omatheusmesmo.qlawkus.tool.shell.PtySessionManager;
import io.quarkus.security.Authenticated;

@Path("/api/test/pty")
@Authenticated
public class PtyTestResource {

    private final InteractiveShellTool interactiveShellTool;
    private final PtySessionManager sessionManager;

    @Inject
    public PtyTestResource(@QlawTool InteractiveShellTool interactiveShellTool, PtySessionManager sessionManager) {
        this.interactiveShellTool = interactiveShellTool;
        this.sessionManager = sessionManager;
    }

    @POST
    @Path("/start")
    public Response startSession(@QueryParam("cmd") String cmd, @QueryParam("workdir") String workdir,
            @QueryParam("prompts") String prompts) {
        try {
            String sessionId = interactiveShellTool.startSession(cmd, workdir, prompts);
            return Response.ok(Map.of("sessionId", sessionId)).build();
        } catch (UnsupportedOperationException e) {
            return Response.ok(Map.of("error", e.getMessage())).build();
        }
    }

    @GET
    @Path("/read/{sessionId}")
    public Response readSession(@PathParam("sessionId") String sessionId, @QueryParam("offset") Integer offset) {
        SessionOutput output = interactiveShellTool.readSession(sessionId, offset);
        return Response.ok(output).build();
    }

    @POST
    @Path("/send/{sessionId}")
    public Response sendInput(@PathParam("sessionId") String sessionId, @QueryParam("input") String input) {
        String result = interactiveShellTool.sendInput(sessionId, input);
        return Response.ok(Map.of("result", result)).build();
    }

    @POST
    @Path("/resize/{sessionId}")
    public Response resize(@PathParam("sessionId") String sessionId, @QueryParam("columns") int columns,
            @QueryParam("rows") int rows) throws IOException {
        sessionManager.resizeSession(sessionId, columns, rows);
        return Response.noContent().build();
    }

    @DELETE
    @Path("/close/{sessionId}")
    public Response closeSession(@PathParam("sessionId") String sessionId) {
        try {
            String result = interactiveShellTool.closeSession(sessionId);
            return Response.ok(Map.of("result", result)).build();
        } catch (UnsupportedOperationException e) {
            return Response.ok(Map.of("error", e.getMessage())).build();
        }
    }

    @GET
    @Path("/list")
    public Response listSessions() {
        List<SessionInfo> sessions = interactiveShellTool.listSessions();
        return Response.ok(sessions).build();
    }
}
