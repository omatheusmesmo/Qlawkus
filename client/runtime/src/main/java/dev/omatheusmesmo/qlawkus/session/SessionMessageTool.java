package dev.omatheusmesmo.qlawkus.session;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolMemoryId;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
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
public class SessionMessageTool implements ConditionalTool, ApprovalSummary {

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
    @Tool("Send a message to another open session of the owner, a separate conversation, when the owner asks for it. That "
            + "session acts on it and answers the owner in its own chat, so no answer comes back here.")
    public String sendToSession(@P("Title or id of the session. An unknown one returns the open ones.") String session,
            @P("What it has to know, complete: it does not see this conversation") String message,
            @ToolMemoryId Object memoryId) {
        try {
            return "Sent to \"" + messages.send(String.valueOf(memoryId), session, message) + "\".";
        } catch (NotSent refused) {
            ToolCallOutcome.report(ToolOutcome.REFUSED);
            return refused.getMessage();
        }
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
