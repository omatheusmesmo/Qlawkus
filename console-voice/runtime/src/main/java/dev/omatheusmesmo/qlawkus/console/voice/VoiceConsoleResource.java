package dev.omatheusmesmo.qlawkus.console.voice;

import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;
import dev.omatheusmesmo.qlawkus.session.OwnerSessions;
import dev.omatheusmesmo.qlawkus.session.SessionOrigin;
import dev.omatheusmesmo.qlawkus.session.SessionRequest;
import dev.omatheusmesmo.qlawkus.session.SessionResolver;
import dev.omatheusmesmo.qlawkus.session.UnknownSessionException;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.net.URI;

/**
 * The voice page: a server-rendered shell whose script opens the live socket, captures the microphone
 * and plays the replies. The page holds no conversation state of its own; the socket shares the chat's
 * conversation.
 */
@Path("/console/voice")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class VoiceConsoleResource {

    private final Template voiceTemplate;
    private final ConsoleVoiceConfig config;
    private final SessionResolver sessions;
    private final OwnerSessions ownerSessions;

    public VoiceConsoleResource(
            @Location("console/voice.html") Template voiceTemplate,
            ConsoleVoiceConfig config,
            SessionResolver sessions,
            OwnerSessions ownerSessions) {
        this.voiceTemplate = voiceTemplate;
        this.config = config;
        this.sessions = sessions;
        this.ownerSessions = ownerSessions;
    }

    @GET
    public Response page(@QueryParam("sessionId") String sessionId, @QueryParam("unknown") String unknown) {
        boolean requested = sessionId != null && !sessionId.isBlank();
        String selectedId = requested ? sessionId.strip() : defaultSessionId();
        String title;
        try {
            title = ownerSessions.context(selectedId).title();
        } catch (UnknownSessionException missing) {
            if (!requested) {
                throw missing;
            }
            return Response.seeOther(URI.create("/console/voice?unknown=1")).build();
        }
        TemplateInstance page = voiceTemplate.data("active", "voice")
                .data("socketPath", VoiceSocket.PATH)
                .data("sessionId", selectedId)
                .data("sessionTitle", title)
                .data("unknown", !requested && "1".equals(unknown))
                .data("hangoverMs", config.hangover().toMillis())
                .data("speechThreshold", config.speechThreshold())
                .data("maxUtteranceMs", config.maxUtteranceDuration().toMillis())
                .data("maxTextChars", config.maxTextChars());
        return Response.ok(page).build();
    }

    private String defaultSessionId() {
        return sessions.resolve(SessionRequest.of(SessionOrigin.VOICE)).id();
    }
}
