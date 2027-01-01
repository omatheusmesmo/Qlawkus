package dev.omatheusmesmo.qlawkus.rest;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.sse.OutboundSseEvent;
import jakarta.ws.rs.sse.Sse;

import org.jboss.resteasy.reactive.RestForm;
import org.jboss.resteasy.reactive.multipart.FileUpload;
import org.jboss.resteasy.reactive.server.ServerExceptionMapper;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentEvent;
import dev.omatheusmesmo.qlawkus.agent.AgentService;
import dev.omatheusmesmo.qlawkus.agent.AgentStream;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.agent.ConversationTurnGate;
import dev.omatheusmesmo.qlawkus.agent.PreModelHandlers;
import dev.omatheusmesmo.qlawkus.agent.ToolProgress;
import dev.omatheusmesmo.qlawkus.agent.TurnId;
import dev.omatheusmesmo.qlawkus.agent.TurnRegistry;
import dev.omatheusmesmo.qlawkus.agent.ledger.TaskStatusService;
import dev.omatheusmesmo.qlawkus.agent.ledger.VerificationNotice;
import dev.omatheusmesmo.qlawkus.attachment.AttachmentChat;
import dev.omatheusmesmo.qlawkus.attachment.AttachmentRejected;
import dev.omatheusmesmo.qlawkus.attachment.ChatAttachment;
import dev.omatheusmesmo.qlawkus.cognition.ConversationLifecycle;
import dev.omatheusmesmo.qlawkus.dto.ChatRequest;
import dev.omatheusmesmo.qlawkus.model.ChatTierRejected;
import dev.omatheusmesmo.qlawkus.model.ChatTiers;
import dev.omatheusmesmo.qlawkus.model.ModelProblems;
import dev.omatheusmesmo.qlawkus.model.TierPin;
import dev.omatheusmesmo.qlawkus.session.Session;
import dev.omatheusmesmo.qlawkus.session.SessionOrigin;
import dev.omatheusmesmo.qlawkus.session.SessionRequest;
import dev.omatheusmesmo.qlawkus.session.SessionResolver;
import dev.omatheusmesmo.qlawkus.session.SessionStatus;
import dev.omatheusmesmo.qlawkus.session.UnknownSessionException;
import io.quarkus.security.Authenticated;
import io.quarkus.security.identity.SecurityIdentity;
import io.smallrye.common.annotation.Blocking;
import io.smallrye.mutiny.Multi;
import io.smallrye.mutiny.Uni;
import io.smallrye.mutiny.infrastructure.Infrastructure;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Chat endpoints. {@code POST /api/chat} streams server-sent events: the reply text as plain unnamed
 * {@code data:} events, exactly as before, plus named events a client may ignore - {@code tool-start}
 * and {@code tool-end} around each tool call and {@code done} at the end of the turn. Their payloads
 * are single-line JSON, and a tool's result is never in them.
 */
@Path("/api")
@Authenticated
public class ApiResource {

    static final String TOOL_START = "tool-start";
    static final String TOOL_END = "tool-end";
    static final String DONE = "done";
    static final String CANCELLED = "cancelled";
    static final String SESSION = "session";
    static final String REST_PROVIDER = "rest";
    private static final Pattern LINE_WITH_SPACE = Pattern.compile("(?<![^\\r\\n]) ");

    private final AgentService agentService;
    private final AgentStream agentStream;
    private final TurnRegistry turnRegistry;
    private final SessionResolver sessions;
    private final PreModelHandlers preModelHandlers;
    private final Instance<AttachmentChat> attachmentChat;
    private final AgentDeliveryContext delivery;
    private final SecurityIdentity identity;
    private final ObjectMapper json;
    private final ConversationLifecycle lifecycle;
    private final TaskStatusService taskStatus;
    private final VerificationNotice verificationNotice;
    private final ConversationTurnGate gate;
    private final ChatTiers chatTiers;

    @Inject
    public ApiResource(AgentService agentService, AgentStream agentStream, TurnRegistry turnRegistry, SessionResolver sessions,
            PreModelHandlers preModelHandlers, Instance<AttachmentChat> attachmentChat, AgentDeliveryContext delivery,
            SecurityIdentity identity, ObjectMapper json, ConversationLifecycle lifecycle, TaskStatusService taskStatus,
            VerificationNotice verificationNotice, ConversationTurnGate gate, ChatTiers chatTiers) {
        this.agentService = agentService;
        this.agentStream = agentStream;
        this.turnRegistry = turnRegistry;
        this.sessions = sessions;
        this.preModelHandlers = preModelHandlers;
        this.attachmentChat = attachmentChat;
        this.delivery = delivery;
        this.identity = identity;
        this.json = json;
        this.lifecycle = lifecycle;
        this.taskStatus = taskStatus;
        this.verificationNotice = verificationNotice;
        this.gate = gate;
        this.chatTiers = chatTiers;
    }

    @GET
    @Path("/chat/tiers")
    @Produces(MediaType.APPLICATION_JSON)
    public Map<String, List<String>> chatTiers() {
        return Map.of("tiers", chatTiers.permitted());
    }

    @POST
    @Path("/chat/sync")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.TEXT_PLAIN)
    public String chatSync(@Valid ChatRequest request) {
        Optional<String> tier = chatTiers.accept(request.tier());
        ResolvedSession resolved = resolveSession(request);
        String conversation = resolved.id();
        if (preModelHandlers.claims(request.message())) {
            return preModelHandlers.handle(request.message(), restOrigin(conversation));
        }
        if (ConversationLifecycle.isResetCommand(request.message())) {
            return lifecycle.clear(conversation).reply();
        }
        Optional<String> statusReply = taskStatus.tryAnswer(conversation, request.message());
        if (statusReply.isPresent()) {
            return statusReply.get();
        }
        AgentDeliveryContext.Snapshot previous = delivery.snapshot();
        delivery.restore(restOrigin(conversation));
        try {
            return gate.exclusively(conversation, () -> syncTurn(conversation, request.message(), tier));
        } finally {
            delivery.restore(previous);
        }
    }

    private String syncTurn(String conversation, String message, Optional<String> tier) {
        lifecycle.beforeTurn(conversation);
        verificationNotice.begin(conversation);
        try {
            return verificationNotice.append(conversation,
                    tier.map(name -> agentService.chatSync(conversation, message, TierPin.to(name)))
                            .orElseGet(() -> agentService.chatSync(conversation, message)));
        } catch (RuntimeException e) {
            if (!ConversationId.isCrew(conversation)) {
                Optional<String> reply = ModelProblems.ownerReply(conversation, e);
                if (reply.isPresent()) {
                    return verificationNotice.append(conversation, reply.get());
                }
            }
            throw e;
        } finally {
            lifecycle.afterTurn(conversation);
        }
    }

    @POST
    @Path("/chat")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.SERVER_SENT_EVENTS)
    public Multi<OutboundSseEvent> chat(@Valid ChatRequest request, @Context Sse sse) {
        Optional<String> tier = chatTiers.accept(request.tier());
        ResolvedSession resolved = resolveSession(request);
        if (preModelHandlers.claims(request.message())) {
            AgentDeliveryContext.Snapshot origin = restOrigin(resolved.id());
            return Uni.createFrom().item(() -> preModelHandlers.handle(request.message(), origin))
                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                    .onItem().transformToMulti(reply -> answeredBeforeTheModel(sse, reply, resolved));
        }
        ToolProgress mode = request.effectiveToolProgress();
        String conversation = resolved.id();
        if (ConversationLifecycle.isResetCommand(request.message())) {
            return Uni.createFrom().item(() -> lifecycle.clear(conversation).reply())
                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                    .onItem().transformToMulti(reply -> answeredBeforeTheModel(sse, reply, resolved));
        }
        Optional<String> statusReply = taskStatus.tryAnswer(conversation, request.message());
        if (statusReply.isPresent()) {
            return Uni.createFrom().item(statusReply::get)
                    .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                    .onItem().transformToMulti(reply -> answeredBeforeTheModel(sse, reply, resolved));
        }
        String turnId = TurnId.next();
        Multi<OutboundSseEvent> reply = agentStream.stream(conversation, request.message(),
                restOrigin(conversation), turnId, tier)
                .runSubscriptionOn(Infrastructure.getDefaultWorkerPool())
                .onItem().transformToIterable(event -> frame(event, mode, sse));
        return turnRegistry.track(turnId, Multi.createBy().concatenating().streams(
                Multi.createFrom().item(sessionEvent(sse, resolved, turnId)), reply));
    }

    @POST
    @Path("/chat/turns/{turnId}/cancel")
    public Response cancelTurn(@PathParam("turnId") String turnId) {
        if (!turnRegistry.cancel(turnId)) {
            return Response.status(Response.Status.NOT_FOUND).type(MediaType.APPLICATION_JSON)
                    .entity(Map.of("error", "No running turn with that id.")).build();
        }
        return Response.noContent().build();
    }

    @POST
    @Path("/chat")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.SERVER_SENT_EVENTS)
    @Blocking
    public Multi<OutboundSseEvent> chatWithAttachments(
            @HeaderParam("X-Qlawkus-Attachments") String attachmentRequest,
            @RestForm("message") String message,
            @RestForm("toolProgress") String toolProgress,
            @RestForm("attachments") List<FileUpload> uploads,
            @Context Sse sse) {
        // Multipart is a browser-simple content type. Require an explicit, non-simple header
        // so a cross-origin form cannot submit this request with cached Basic authorization.
        if (!"1".equals(attachmentRequest)) {
            throw attachmentError(Response.Status.BAD_REQUEST, "Set X-Qlawkus-Attachments to 1.");
        }
        requestedToolProgress(toolProgress);
        if (preModelHandlers.claims(message)) {
            ResolvedSession resolved = resolveSession(new ChatRequest(message == null ? "" : message));
            return answeredBeforeTheModel(sse, preModelHandlers.handle(message, restOrigin(resolved.id())), resolved);
        }
        if (!attachmentChat.isResolvable()) {
            throw attachmentError(Response.Status.SERVICE_UNAVAILABLE,
                    "Attachment analysis is unavailable in this distribution.");
        }
        if (message != null && message.length() > ChatAttachment.MAX_QUESTION_CHARS) {
            throw attachmentError(Response.Status.BAD_REQUEST, "The attachment question can contain up to 16,000 characters.");
        }
        if (uploads == null || uploads.isEmpty() || uploads.size() > ChatAttachment.MAX_COUNT) {
            throw new AttachmentRejected("Send between one and three attachments per message.");
        }
        List<ChatAttachment> attachments = uploads.stream()
                .map(upload -> new ChatAttachment(upload.contentType(), upload.size(), () -> readUpload(upload)))
                .toList();
        long start = System.nanoTime();
        String reply = attachmentChat.get().answer(message, attachments);
        long duration = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        return Multi.createFrom().items(plain(sse, reply), named(sse, DONE,
                doneNode(new AgentEvent.Done(null, null, 0, duration, List.of()))));
    }

    private Multi<OutboundSseEvent> answeredBeforeTheModel(Sse sse, String reply, ResolvedSession resolved) {
        return Multi.createBy().concatenating().streams(
                Multi.createFrom().item(sessionEvent(sse, resolved)),
                Multi.createFrom().items(plain(sse, reply), named(sse, DONE,
                        doneNode(new AgentEvent.Done(null, null, 0, 0, List.of())))));
    }

    @ServerExceptionMapper
    public Response chatTierRejected(ChatTierRejected failure) {
        return Response.status(failure.status())
                .type(MediaType.APPLICATION_JSON)
                .entity(Map.of("error", failure.getMessage()))
                .build();
    }

    @ServerExceptionMapper
    public Response unknownSession(UnknownSessionException failure) {
        return Response.status(Response.Status.NOT_FOUND)
                .type(MediaType.APPLICATION_JSON)
                .entity(Map.of("error", failure.getMessage()))
                .build();
    }

    @ServerExceptionMapper
    public Response attachmentRejected(AttachmentRejected failure) {
        return Response.status(Response.Status.BAD_REQUEST)
                .type(MediaType.TEXT_PLAIN)
                .entity(failure.getMessage())
                .build();
    }

    /**
     * Reads the optional {@code toolProgress} form field with the vocabulary the JSON body uses, so an
     * unknown name is refused the same way. The analysis runs outside the tool loop and emits no tool
     * events yet, so the mode has nothing to hide today; reading it keeps both request shapes one
     * contract for the day this path streams tool activity.
     */
    private static ToolProgress requestedToolProgress(String name) {
        try {
            return ToolProgress.parse(name);
        } catch (IllegalArgumentException unknown) {
            throw attachmentError(Response.Status.BAD_REQUEST,
                    "toolProgress must be one of off, status, preview or verbose.");
        }
    }

    private static byte[] readUpload(FileUpload upload) {
        try (var stream = Files.newInputStream(upload.uploadedFile())) {
            return ChatAttachment.readBounded(stream);
        } catch (IOException unavailable) {
            throw new AttachmentRejected("Could not read the uploaded attachment.");
        }
    }

    private static WebApplicationException attachmentError(Response.Status status, String message) {
        return new WebApplicationException(Response.status(status).type(MediaType.TEXT_PLAIN).entity(message).build());
    }

    private Iterable<OutboundSseEvent> frame(AgentEvent event, ToolProgress mode, Sse sse) {
        return switch (event) {
            case AgentEvent.Text text -> List.of(plain(sse, text.chunk()));
            case AgentEvent.ToolStart start when mode.showsTools() -> List.of(named(sse, TOOL_START,
                    toolNode(start, mode.detail(start.arguments()))));
            case AgentEvent.ToolEnd end when mode.showsTools() -> List.of(named(sse, TOOL_END,
                    toolEndNode(end)));
            case AgentEvent.Done done -> List.of(named(sse, DONE, doneNode(done)));
            case AgentEvent.Cancelled cancelled -> List.of(named(sse, CANCELLED,
                    json.createObjectNode().put("durationMs", cancelled.durationMs())));
            case AgentEvent.ToolEvent ignored -> List.of();
        };
    }

    /**
     * Quarkus writes {@code data:} with no space after it, and a client drops the first space it finds there. So a
     * line that starts with one gets another, or the words of a streamed reply run into each other.
     */
    private OutboundSseEvent plain(Sse sse, String chunk) {
        return sse.newEventBuilder().data(LINE_WITH_SPACE.matcher(chunk).replaceAll("  ")).build();
    }

    private OutboundSseEvent named(Sse sse, String name, ObjectNode payload) {
        try {
            return sse.newEventBuilder().name(name)
                    .data(json.writeValueAsString(payload)).build();
        } catch (JacksonException e) {
            throw new IllegalStateException("Could not serialize the " + name + " event", e);
        }
    }

    private ObjectNode toolNode(AgentEvent.ToolStart start, String detail) {
        ObjectNode node = json.createObjectNode().put("id", start.id()).put("name", start.name());
        if (detail != null) {
            node.put("arguments", detail);
        }
        return node;
    }

    private ObjectNode toolEndNode(AgentEvent.ToolEnd end) {
        return json.createObjectNode().put("id", end.id()).put("name", end.name())
                .put("ok", end.ok()).put("durationMs", end.durationMs());
    }

    private ObjectNode doneNode(AgentEvent.Done done) {
        ObjectNode node = json.createObjectNode().put("toolCalls", done.toolCalls())
                .put("durationMs", done.durationMs());
        if (done.inputTokens() != null) {
            node.put("inputTokens", done.inputTokens());
        }
        if (done.outputTokens() != null) {
            node.put("outputTokens", done.outputTokens());
        }
        done.recalledFactIds().forEach(node.putArray("recalledFactIds")::add);
        return node;
    }

    private AgentDeliveryContext.Snapshot restOrigin(String conversation) {
        return new AgentDeliveryContext.Snapshot(conversation, REST_PROVIDER, null, identity.getPrincipal().getName());
    }

    private ResolvedSession resolveSession(ChatRequest request) {
        SessionRequest sessionRequest = SessionRequest.of(SessionOrigin.REST);
        if (request.namedSession()) {
            sessionRequest = sessionRequest.inSession(request.sessionId().strip());
        }
        Session resolved = sessions.resolve(sessionRequest);
        if (resolved.status() == SessionStatus.CLOSED) {
            throw new UnknownSessionException(resolved.id());
        }
        String title = resolved.title() == null || resolved.title().isBlank() ? resolved.id() : resolved.title();
        return new ResolvedSession(resolved.id(), title);
    }

    private OutboundSseEvent sessionEvent(Sse sse, ResolvedSession resolved) {
        ObjectNode node = json.createObjectNode().put("id", resolved.id()).put("title", resolved.title());
        return named(sse, SESSION, node);
    }

    private OutboundSseEvent sessionEvent(Sse sse, ResolvedSession resolved, String turnId) {
        ObjectNode node = json.createObjectNode().put("id", resolved.id()).put("title", resolved.title())
                .put("turnId", turnId);
        return named(sse, SESSION, node);
    }

    private record ResolvedSession(String id, String title) {
    }
}
