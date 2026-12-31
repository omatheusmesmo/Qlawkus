package dev.omatheusmesmo.qlawkus.console.management;

import java.net.URI;
import java.util.List;

import jakarta.enterprise.inject.Instance;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import dev.omatheusmesmo.qlawkus.attachment.AttachmentChat;
import dev.omatheusmesmo.qlawkus.console.ConsoleConfig;
import dev.omatheusmesmo.qlawkus.dto.SessionContextItem;
import dev.omatheusmesmo.qlawkus.dto.SessionListItem;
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
 * The chat page: a server-rendered shell whose script talks to the existing {@code POST /api/chat}
 * SSE endpoint from the browser. Nothing about the conversation is held here, so the page shares
 * whatever working memory that endpoint resolves (the shared conversation when
 * {@code qlawkus.agent.shared-context} is on, the REST one otherwise).
 *
 * <p>
 * The tool-progress mode comes from {@code qlawkus.console.chat.tool-progress}. The page sends it
 * with each message, so the endpoint itself leaves out whatever the mode hides.
 */
@Path("/console/chat")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class ChatConsoleResource {

    static final String CHAT_ENDPOINT = "/api/chat";

    private final Template chatTemplate;
    private final ConsoleConfig config;
    private final Instance<AttachmentChat> attachments;
    private final OwnerSessions ownerSessions;
    private final SessionResolver sessionResolver;
    private final FirstTasks firstTasks;

    public ChatConsoleResource(@Location("console/chat.html") Template chatTemplate, ConsoleConfig config,
            Instance<AttachmentChat> attachments, OwnerSessions ownerSessions, SessionResolver sessionResolver,
            FirstTasks firstTasks) {
        this.chatTemplate = chatTemplate;
        this.config = config;
        this.attachments = attachments;
        this.ownerSessions = ownerSessions;
        this.sessionResolver = sessionResolver;
        this.firstTasks = firstTasks;
    }

    @GET
    public Response page(@QueryParam("sessionId") String sessionId, @QueryParam("unknown") String unknown,
            @QueryParam("firstTask") String firstTask) {
        List<SessionListItem> openSessions = ownerSessions.openForSelector();
        boolean requested = sessionId != null && !sessionId.isBlank();
        String selectedId = requested ? sessionId.strip() : defaultSessionId();
        SessionContextItem context;
        try {
            context = ownerSessions.context(selectedId);
        } catch (UnknownSessionException missing) {
            if (!requested) {
                throw missing;
            }
            return Response.seeOther(URI.create("/console/chat?unknown=1")).build();
        }
        TemplateInstance page = chatTemplate.data("active", "chat")
                .data("endpoint", CHAT_ENDPOINT)
                .data("attachmentsEnabled", attachments.isResolvable())
                .data("toolProgress", config.chat().toolProgress().wireName())
                .data("openSessions", openSessions)
                .data("listed", openSessions.stream().anyMatch(session -> session.id().equals(selectedId)))
                .data("sessionId", selectedId)
                .data("sessionTitle", context.title())
                .data("contextPercent", context.contextPercent())
                .data("lastCompaction", formatLastCompaction(context))
                .data("firstTasks", firstTasks.open())
                .data("draft", firstTasks.promptOf(firstTask).orElse(""))
                .data("unknown", !requested && "1".equals(unknown));
        return Response.ok(page).build();
    }

    private String defaultSessionId() {
        return sessionResolver.resolve(SessionRequest.of(SessionOrigin.REST)).id();
    }

    private static String formatLastCompaction(SessionContextItem context) {
        if (context.lastCompactionAt() == null) {
            return "never";
        }
        return context.lastCompactionAt().toString();
    }
}
