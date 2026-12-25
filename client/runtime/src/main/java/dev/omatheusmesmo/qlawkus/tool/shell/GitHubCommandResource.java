package dev.omatheusmesmo.qlawkus.tool.shell;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import jakarta.annotation.security.PermitAll;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import io.smallrye.common.annotation.Blocking;
import io.vertx.ext.web.RoutingContext;

/** Loopback-only entry point for the tokenless {@code gh} and {@code git} clients in agentdev's PATH. */
@Path("/internal/github")
@PermitAll
@ApplicationScoped
public class GitHubCommandResource {

    static final String CONVERSATION_HEADER = "X-Qlawkus-Conversation-Token";

    private final GitHubCommandBroker broker;

    @Inject
    public GitHubCommandResource(GitHubCommandBroker broker) {
        this.broker = broker;
    }

    @Context
    RoutingContext routingContext;

    @POST
    @Path("/gh")
    @Blocking
    @Consumes(MediaType.APPLICATION_OCTET_STREAM)
    public Response gh(InputStream request) throws IOException {
        if (!authorizedRequest()) {
            return Response.status(Response.Status.FORBIDDEN).entity("GitHub broker access is denied\n").build();
        }
        String token = conversationToken();
        return commandResult(request, body -> broker.gh(body, token));
    }

    @POST
    @Path("/git")
    @Blocking
    @Consumes(MediaType.APPLICATION_OCTET_STREAM)
    public Response git(InputStream request) throws IOException {
        if (!authorizedRequest()) {
            return Response.status(Response.Status.FORBIDDEN).entity("GitHub broker access is denied\n").build();
        }
        return commandResult(request, broker::git);
    }

    private static Response commandResult(InputStream request,
            java.util.function.Function<byte[], GitHubCommandBroker.CommandResult> command) throws IOException {
        byte[] body = request.readNBytes(GitHubCommandBroker.MAX_REQUEST_BYTES + 1);
        if (body.length > GitHubCommandBroker.MAX_REQUEST_BYTES) {
            return Response.status(Response.Status.REQUEST_ENTITY_TOO_LARGE)
                    .entity("GitHub broker request is too large\n")
                    .build();
        }
        return result(command.apply(body));
    }

    private String conversationToken() {
        return routingContext.request().getHeader(CONVERSATION_HEADER);
    }

    private boolean authorizedRequest() {
        return isLoopback(routingContext.request().remoteAddress().hostAddress())
                && broker.authorized(routingContext.request().getHeader("Authorization"));
    }

    private static Response result(GitHubCommandBroker.CommandResult result) {
        if (result.rejected()) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .type(MediaType.TEXT_PLAIN_TYPE)
                    .entity(result.stderr())
                    .build();
        }
        Response.ResponseBuilder response = Response.ok(result.stdout(), MediaType.APPLICATION_OCTET_STREAM_TYPE)
                .header("X-Qlawkus-Exit-Code", result.exitCode())
                .header("X-Qlawkus-Stderr", Base64.getEncoder().encodeToString(
                        result.stderr().getBytes(StandardCharsets.UTF_8)));
        if (result.gitBundle()) {
            response.header("X-Qlawkus-Git-Bundle", "true");
        }
        if (!result.shallow().isEmpty()) {
            response.header("X-Qlawkus-Git-Shallow", String.join(",", result.shallow()));
        }
        return response.build();
    }

    private static boolean isLoopback(String address) {
        if (address == null || address.isBlank()) {
            return false;
        }
        try {
            return InetAddress.getByName(address).isLoopbackAddress();
        } catch (UnknownHostException ignored) {
            return false;
        }
    }
}
