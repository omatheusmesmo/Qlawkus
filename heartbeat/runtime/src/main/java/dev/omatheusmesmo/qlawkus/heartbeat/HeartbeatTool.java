package dev.omatheusmesmo.qlawkus.heartbeat;

import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalEffect;
import dev.omatheusmesmo.qlawkus.approval.ApprovalSummary;
import dev.omatheusmesmo.qlawkus.approval.ApprovedExecution;
import dev.omatheusmesmo.qlawkus.config.AdminAuthConfig;
import dev.omatheusmesmo.qlawkus.task.OwnerChatDirectory;
import dev.omatheusmesmo.qlawkus.task.TaskAudit;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.Toolkit;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.OutlivesTheTurn;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.ViewOf;
import tools.jackson.databind.JsonNode;

@QlawTool(capturePayload = false)
@Toolkit(name = "heartbeat", description = "read and change the periodic checklist run")
@ApplicationScoped
public class HeartbeatTool implements ApprovalSummary {

    private final HeartbeatService service;
    private final AgentDeliveryContext delivery;
    private final OwnerChatDirectory ownerChats;
    private final AdminAuthConfig auth;

    @Inject
    HeartbeatTool(HeartbeatService service, AgentDeliveryContext delivery, OwnerChatDirectory ownerChats,
            AdminAuthConfig auth) {
        this.service = service;
        this.delivery = delivery;
        this.ownerChats = ownerChats;
        this.auth = auth;
    }

    @ToolAccess(AccessClass.READ)
    @ViewOf("heartbeat")
    @Tool("Show the heartbeat checklist, state, budgets and known notification providers. The heartbeat is a periodic agent turn that "
            + "runs the owner's checklist, and scheduled reminders use scheduleTask.")
    public String heartbeatStatus() {
        if (!directOwner()) {
            return "Heartbeat settings require a direct request in an authorized owner conversation.";
        }
        return describe(service.status());
    }

    @ToolAccess(AccessClass.UPDATE)
    @OutlivesTheTurn
    @Tool("Change heartbeat settings, only when the owner requests it in this conversation. Give only what changes: what "
            + "you leave out stays as it is. Every beat runs the checklist as an agent turn with your tools, where "
            + "anything that changes something waits for the owner's approval, and only a reply other than HEARTBEAT_OK "
            + "reaches the owner. Do not reuse a task prompt as a heartbeat.")
    public String configureHeartbeat(
            @P(value = "True to run it, false to pause it.", required = false) Boolean enabled,
            @P(value = "Interval in minutes, at least the configured minimum.", required = false) Integer intervalMinutes,
            @P(value = "The whole checklist the owner approved, up to 1000 characters. It replaces the saved one, so to add "
                    + "or drop an item read that one with heartbeatStatus first.", required = false) String prompt,
            @P(value = "A provider from heartbeatStatus to send alerts to, or local to keep them local.", required = false) String provider) {
        if (!directOwner()) {
            return "Heartbeat settings require a direct request in an authorized owner conversation.";
        }
        try {
            return describe(service.change(saved -> saved.with(enabled, intervalMinutes, prompt, provider)));
        } catch (IllegalArgumentException failure) {
            return failure.getMessage();
        } catch (IllegalStateException failure) {
            return "Heartbeat settings could not be saved.";
        }
    }

    private boolean directOwner() {
        if (TaskAudit.currentRun() != null) {
            return false;
        }
        if (ApprovedExecution.active()) {
            return true;
        }
        var context = delivery.snapshot();
        if (context.authenticatedOwner() != null) {
            return auth.username().equals(context.authenticatedOwner());
        }
        return delivery.hasDeliveryInfo() && ownerChats.lastChat(context.providerId())
                .filter(chat -> context.chatId().equals(chat.chatId())).isPresent();
    }

    private static String describe(HeartbeatStatus status) {
        String last = status.lastRun() == null ? "none" : status.lastRun().outcome().name();
        return "Heartbeat %s. Interval %d min (minimum %d). Next run %s. Last outcome %s. "
                .concat("Remaining daily runs %d. Alerts go to %s. Providers %s. Storage available %s.\nChecklist:\n%s")
                .formatted(status.settings().enabled() ? "enabled" : "disabled", status.settings().intervalMinutes(),
                        status.minimumIntervalMinutes(), status.nextRun() == null ? "none" : status.nextRun(),
                        last, status.remainingDailyRuns(),
                        status.settings().provider() == null ? HeartbeatSettings.LOCAL : status.settings().provider(),
                        status.availableProviders(), status.storageAvailable(), status.settings().prompt());
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments) {
        return HeartbeatSummaries.TABLE.describe(toolName, arguments);
    }

    @Override
    public Optional<ApprovalEffect> describe(String toolName, JsonNode arguments, String language) {
        return HeartbeatSummaries.TABLE.describe(toolName, arguments, language);
    }
}
