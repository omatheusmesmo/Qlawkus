package dev.omatheusmesmo.qlawkus.console.management;

import jakarta.enterprise.inject.Instance;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.attachment.AttachmentChat;
import dev.omatheusmesmo.qlawkus.console.ConsoleConfig;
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

    public ChatConsoleResource(@Location("console/chat.html") Template chatTemplate, ConsoleConfig config,
            Instance<AttachmentChat> attachments) {
        this.chatTemplate = chatTemplate;
        this.config = config;
        this.attachments = attachments;
    }

    @GET
    public TemplateInstance page() {
        return chatTemplate.data("active", "chat")
                .data("endpoint", CHAT_ENDPOINT)
                .data("attachmentsEnabled", attachments.isResolvable())
                .data("toolProgress", config.chat().toolProgress().wireName());
    }
}
