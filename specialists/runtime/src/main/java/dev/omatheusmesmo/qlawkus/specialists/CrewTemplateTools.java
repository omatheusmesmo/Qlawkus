package dev.omatheusmesmo.qlawkus.specialists;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import jakarta.enterprise.context.ApplicationScoped;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.AgentTurn;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.config.AdminAuthConfig;
import dev.omatheusmesmo.qlawkus.tool.FollowUpTools;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.Toolkit;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.ToolEgress;
import dev.omatheusmesmo.qlawkus.tool.access.ViewOf;

/**
 * Model-facing tools for listing, viewing, proposing, and running saved crew templates. Proposals always create an
 * unconfirmed draft and require owner confirmation; only confirmed templates can be run.
 */
@QlawTool(capturePayload = false)
@Toolkit(name = "crew-templates", description = "list, view, propose and run saved crews")
@ApplicationScoped
public class CrewTemplateTools implements FollowUpTools {

    private static final Set<String> FOLLOW_UPS = Set.of("viewCrewTemplate", "runCrewTemplate");

    static final String NO_NESTING = "Not run: a crew worker cannot propose or run crew templates.";

    private final CrewTemplateService templates;
    private final CrewService crews;
    private final AgentDeliveryContext delivery;
    private final AdminAuthConfig admin;

    CrewTemplateTools(CrewTemplateService templates, CrewService crews, AgentDeliveryContext delivery,
            AdminAuthConfig admin) {
        this.templates = templates;
        this.crews = crews;
        this.delivery = delivery;
        this.admin = admin;
    }

    @Override
    public Set<String> followUps() {
        return FOLLOW_UPS;
    }

    @Override
    public boolean hasSubject(String toolName, String conversation) {
        return templates.hasTemplates();
    }

    @ToolAccess(AccessClass.READ)
    @Tool("List saved crew templates, distinguishing confirmed templates from unconfirmed drafts, with their "
            + "placeholders and fixed worker grants.")
    public String listCrewTemplates() {
        return authorized(() -> {
            List<CrewTemplateView> entries = templates.views();
            if (entries.isEmpty()) {
                return "No crew templates registered.";
            }
            StringBuilder text = new StringBuilder();
            for (CrewTemplateView template : entries) {
                if (!text.isEmpty()) {
                    text.append('\n');
                }
                text.append(header(template.id(), template.title(), template.confirmed(), template.unattended(),
                        template.origin() == CrewTemplateView.Origin.SHIPPED));
                if (!template.placeholders().isEmpty()) {
                    text.append(" placeholders: ").append(String.join(", ", template.placeholders()));
                }
                for (CrewTemplateTask task : template.tasks()) {
                    text.append("\n- ").append(task.name()).append(": ").append(grant(task));
                }
            }
            return text.toString();
        });
    }

    @ToolAccess(AccessClass.READ)
    @ViewOf("crew template")
    @Tool("Show a saved crew template without running it: its budget, placeholders and each task's grant and full brief. "
            + "With values, also show the Inputs block every worker's brief would end with.")
    public String viewCrewTemplate(
            @P("Crew template id from listCrewTemplates.") String id,
            @P(value = "Placeholder values to preview, keyed by placeholder name: all of them or none.", required = false) Map<String, String> values) {
        return authorized(() -> {
            CrewTemplateService.Preview preview = templates.preview(id, values);
            CrewTemplate template = preview.template();
            CrewTemplateService.Budget budget = templates.budget();
            StringBuilder text = new StringBuilder(
                    header(template.id(), template.title(), template.confirmed(), template.unattended(),
                            preview.shipped()))
                    .append("\nBudget: up to ").append(budget.maxToolCalls()).append(" tool calls per worker, ")
                    .append(formatDuration(budget.workerTimeout())).append(" per worker, ")
                    .append(formatDuration(budget.maxDuration())).append(" total, ")
                    .append(budget.contextTokens()).append(" context tokens per worker");
            for (CrewTemplateTask task : template.tasks()) {
                text.append("\n\n").append(task.name()).append(": ").append(grant(task)).append('\n')
                        .append(task.brief());
            }
            if (!template.placeholders().isEmpty()) {
                preview.inputs().ifPresentOrElse(
                        inputs -> text.append("\n\nEvery brief above ends with:\n").append(inputs),
                        () -> text.append("\n\nPlaceholders: ").append(String.join(", ", template.placeholders()))
                                .append(" (no values given)"));
            }
            return text.toString();
        });
    }

    @ToolAccess(AccessClass.READ)
    @Tool("Propose a reusable crew template as an unconfirmed draft for the owner to review and confirm. "
            + "Never confirms or runs the template directly: it only saves a draft and requests owner confirmation "
            + "in the console or via an approval prompt. Placeholders are supplied as data at run time.")
    public String proposeCrewTemplate(
            @P("Short stable id: a lowercase letter, then up to 31 lowercase letters, digits or hyphens.") String id,
            @P("Short title shown to the owner, up to 120 characters.") String title,
            @P("The template tasks, one worker each.") List<CrewTask> tasks,
            @P(value = "Optional placeholder names (such as repo, date) supplied when running the template.", required = false) List<String> placeholders) {
        if (insideWorker()) {
            return NO_NESTING;
        }
        return authorized(() -> {
            CrewTemplateService.ProposalOutcome outcome = templates.propose(id, title, tasks, placeholders,
                    delivery.snapshot());
            return "Saved draft crew template " + outcome.template().id() + " (request " + outcome.requestId()
                    + "). It has NOT been confirmed and cannot run until the owner confirms it in the console or via "
                    + "the approval prompt.";
        });
    }

    @ToolAccess(AccessClass.EXECUTE)
    @Tool("Run an owner-confirmed crew template in the background. Unconfirmed drafts cannot be run. "
            + "Supply a value (up to 200 characters) for every placeholder declared on the template; values are "
            + "passed as data inside the Inputs block. Returns at once with the crew id.")
    @ToolEgress(false)
    public String runCrewTemplate(
            @P("Confirmed crew template id from listCrewTemplates.") String id,
            @P(value = "Placeholder values keyed by placeholder name.", required = false) Map<String, String> values) {
        if (insideWorker()) {
            return NO_NESTING;
        }
        return authorized(() -> {
            AgentDeliveryContext.Snapshot origin = delivery.snapshot();
            String request = AgentTurn.forConversation(origin.memoryId()).flatMap(AgentTurn::request).orElse(null);
            Crew crew = templates.run(id, values,
                    new CrewOrigin(origin.memoryId(), origin.providerId(), origin.chatId(),
                            crews.readOutside(origin.memoryId())),
                    request,
                    ConversationId.HEARTBEAT.equals(origin.memoryId()));
            return crews.placeOf(crew.id())
                    .map(place -> "Queued crew " + crew.id() + " from template " + id + " with "
                            + crew.workers().size() + " worker(s) at position " + place.position() + ", behind "
                            + place.ahead() + " crew(s). It starts by itself and the owner is notified when it "
                            + "finishes. Do not wait for it.")
                    .orElseGet(() -> "Started crew " + crew.id() + " from template " + id + " with "
                            + crew.workers().size() + " worker(s). Do not wait for it.");
        });
    }

    private static String header(String id, String title, boolean confirmed, boolean unattended, boolean shipped) {
        return id + " [" + (confirmed ? "confirmed" : "draft")
                + (shipped ? ", shipped" : "")
                + (unattended ? ", unattended" : "") + "] \"" + title + '"';
    }

    private static String formatDuration(Duration duration) {
        long seconds = duration.toSeconds();
        if (seconds > 0 && seconds % 3600 == 0) {
            return (seconds / 3600) + "h";
        }
        if (seconds > 0 && seconds % 60 == 0) {
            return (seconds / 60) + "m";
        }
        return seconds + "s";
    }

    private static String grant(CrewTemplateTask task) {
        StringBuilder text = new StringBuilder("access ").append(task.access().word());
        if (!task.tools().isEmpty()) {
            text.append(", only ").append(String.join(", ", task.tools()));
        }
        text.append(", model ").append(task.model().word());
        if (task.specialist() != null) {
            text.append(", role ").append(task.specialist());
        }
        if (!task.after().isEmpty()) {
            text.append(", after ").append(String.join(", ", task.after()));
        }
        if (task.requiresSuccess()) {
            text.append(", requires-success");
        }
        if (task.worktree() != null) {
            text.append(", worktree of ").append(task.worktree());
        }
        return text.toString();
    }

    private boolean insideWorker() {
        return ConversationId.isCrew(delivery.memoryId());
    }

    private String authorized(Supplier<String> action) {
        if (!OwnerConversation.isAuthenticated(delivery, admin)) {
            return "An authenticated owner conversation is required to manage crew templates.";
        }
        try {
            return action.get();
        } catch (SpecialistProblem failure) {
            return "Error: " + failure.getMessage();
        }
    }
}
