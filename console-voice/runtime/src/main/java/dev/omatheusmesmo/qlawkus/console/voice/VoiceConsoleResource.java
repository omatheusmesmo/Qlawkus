package dev.omatheusmesmo.qlawkus.console.voice;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.NotFoundException;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.session.OwnerSessions;
import dev.omatheusmesmo.qlawkus.session.SessionOrigin;
import dev.omatheusmesmo.qlawkus.session.SessionRequest;
import dev.omatheusmesmo.qlawkus.session.SessionResolver;
import dev.omatheusmesmo.qlawkus.session.UnknownSessionException;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;

/**
 * Voice is a layer on the chat page, not a page of its own. {@code /console/voice} sends the owner to the
 * chat with the layer open, and {@code /console/voice/layer} serves the layer's body as a fragment the chat
 * loads when the layer first opens: the voice markup and its settings stay in this extension, so a console
 * without it has no voice code to load. The fragment holds no conversation state; the socket shares the
 * chat's conversation.
 */
@Path("/console/voice")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class VoiceConsoleResource {

    private final Template layerTemplate;
    private final ConsoleVoiceConfig config;
    private final SessionResolver sessions;
    private final OwnerSessions ownerSessions;

    public VoiceConsoleResource(
            @Location("console/voice-layer.html") Template layerTemplate,
            ConsoleVoiceConfig config,
            SessionResolver sessions,
            OwnerSessions ownerSessions) {
        this.layerTemplate = layerTemplate;
        this.config = config;
        this.sessions = sessions;
        this.ownerSessions = ownerSessions;
    }

    @GET
    public Response page(@QueryParam("sessionId") String sessionId) {
        boolean requested = sessionId != null && !sessionId.isBlank();
        String query = requested
                ? "sessionId=" + URLEncoder.encode(sessionId.strip(), StandardCharsets.UTF_8) + "&mode=voice"
                : "mode=voice";
        return Response.status(Response.Status.FOUND).header("Location", "/console/chat?" + query).build();
    }

    @GET
    @Path("layer")
    public TemplateInstance layer(@QueryParam("sessionId") String sessionId) {
        boolean requested = sessionId != null && !sessionId.isBlank();
        String selectedId = requested ? sessionId.strip() : defaultSessionId();
        try {
            ownerSessions.context(selectedId);
        } catch (UnknownSessionException missing) {
            throw new NotFoundException("Unknown session");
        }
        return layerTemplate
                .data("socketPath", VoiceSocket.PATH)
                .data("sessionId", selectedId)
                .data("hangoverMs", config.hangover().toMillis())
                .data("speechThreshold", config.speechThreshold())
                .data("maxUtteranceMs", config.maxUtteranceDuration().toMillis())
                .data("maxTextChars", config.maxTextChars());
    }

    private String defaultSessionId() {
        return sessions.resolve(SessionRequest.of(SessionOrigin.VOICE)).id();
    }
}
