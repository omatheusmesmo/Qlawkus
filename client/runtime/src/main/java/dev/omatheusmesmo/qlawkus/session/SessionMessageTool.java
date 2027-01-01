package dev.omatheusmesmo.qlawkus.session;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.approval.SettlesArguments;
import dev.omatheusmesmo.qlawkus.metrics.ToolCallOutcome;
import dev.omatheusmesmo.qlawkus.metrics.ToolOutcome;
import dev.omatheusmesmo.qlawkus.session.SessionMessages.NotSent;
import dev.omatheusmesmo.qlawkus.tool.ConditionalTool;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.OutlivesTheTurn;
import dev.omatheusmesmo.qlawkus.tool.access.ToolEgress;
import tools.jackson.databind.JsonNode;

/** Lets a session write to another one. It is offered only while the owner has more than one open. */
@QlawTool
@ApplicationScoped
public class SessionMessageTool implements ConditionalTool, ApprovalSummary, SettlesArguments {

    static final String SEND = "sendToSession";

    private final SessionMessages messages;
    private final SessionMailbox mailbox;

    @Inject
    public SessionMessageTool(SessionMessages messages, SessionMailbox mailbox) {
        this.messages = messages;
        this.mailbox = mailbox;
    }

    @Override
    public boolean isUsable() {
        return mailbox.hasSeveral();
    }

    @ToolEgress(false)
    @OutlivesTheTurn
    @Tool("Send a message to another open session of the owner when asked. Set expectReply when one answer should come back.")
    public String sendToSession(@P("Title or id of the session. An unknown one returns the open ones.") String session,
            @P("What it has to know, complete: it does not see this conversation") String message,
            @P(value = "Expect one reply back from that session.", required = false) Boolean expectReply,
            @ToolMemoryId Object memoryId) {
        try {
            return "Sent to \"" + messages.send(String.valueOf(memoryId), session, message, Boolean.TRUE.equals(expectReply))
                    + "\".";
        } catch (NotSent refused) {
            ToolCallOutcome.report(ToolOutcome.REFUSED);
            return refused.getMessage();
        }
    }

    @Override
    public JsonNode settle(String toolName, JsonNode arguments, String memoryId) {
        if (!SEND.equals(toolName) || memoryId == null || !arguments.path("expectReply").asBoolean(false)) {
            return arguments;
        }
        String target = arguments.path("session").asString("");
        Optional<Session> resolved = mailbox.resolve(memoryId, target);
        if (resolved.isPresent() && mailbox.expectsReply(resolved.get().id(), memoryId)) {
            throw new IllegalArgumentException(SessionMessages.REPLY_TO_REPLY_REFUSAL);
        }
        return arguments;
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments) {
        return SessionSummaries.TABLE.describe(toolName, arguments);
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments, String language) {
        return SessionSummaries.TABLE.describe(toolName, arguments, language);
    }
}
