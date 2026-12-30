package dev.omatheusmesmo.qlawkus.permission;

import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.approval.ApprovalStatus;
import dev.omatheusmesmo.qlawkus.card.MessageCard;
import dev.omatheusmesmo.qlawkus.guard.UntrustedFrame;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.ViewOf;

/**
 * Lets the model say what a plan will need the owner for before it starts. It decides, cancels and changes nothing.
 *
 * <p>
 * What a waiting request says is shown only in the conversation that raised it, with the redacted line of its card: a
 * tool cannot tell a guest from the owner, and the arguments of a call can carry what the owner did not mean for others.
 */
@QlawTool
@ApplicationScoped
public class PermissionViewTool {

    static final int MAX_WAITING = 8;

    private static final String ALSO = "A call can also wait for the owner after you read something from outside, or in a turn "
            + "nobody is watching.";

    private final PermissionService permissions;
    private final ApprovalService approvals;
    private final AgentDeliveryContext delivery;

    @Inject
    public PermissionViewTool(PermissionService permissions, ApprovalService approvals, AgentDeliveryContext delivery) {
        this.permissions = permissions;
        this.approvals = approvals;
        this.delivery = delivery;
    }

    @ToolAccess(AccessClass.READ)
    @ViewOf("permissions")
    @Tool("Show which tools run freely, ask the owner or are denied, and what waits for the owner now.")
    public String viewPermissions(
            @P(value = "Exact name of one tool, to explain only that one", required = false) String tool) {
        String levels = tool == null || tool.isBlank() ? overview(permissions.overview()) : explained(tool.strip());
        return levels + "\n" + ALSO + "\n" + waiting();
    }

    private String overview(PermissionOverview overview) {
        List<String> lines = new ArrayList<>();
        lines.add("Preset: " + Objects.requireNonNullElse(overview.preset(), "custom"));
        lines.add("Any group: " + levels(overview.defaults()));
        overview.groups().forEach(group -> {
            Map<AccessClass, PermissionOverview.Cell> different = group.cells().entrySet().stream()
                    .filter(cell -> cell.getValue().level() != overview.defaults().get(cell.getKey()).level())
                    .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
            if (!different.isEmpty()) {
                lines.add("Group " + group.group() + ": " + levels(different));
            }
        });
        overview.tools().forEach((tool, level) -> lines.add("Tool " + tool + ": " + level.label()));
        List<String> asked = permissions.askedDespiteTheMatrix();
        if (!asked.isEmpty()) {
            lines.add("These ask whatever is said above: " + String.join(", ", asked));
        }
        return String.join("\n", lines);
    }

    private static String levels(Map<AccessClass, PermissionOverview.Cell> cells) {
        return cells.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .map(cell -> cell.getKey().name().toLowerCase(Locale.ROOT) + " " + cell.getValue().level().label())
                .collect(Collectors.joining(", "));
    }

    private String explained(String tool) {
        PermissionService.Explanation explanation = permissions.explain(tool);
        return "Tool " + tool + " (group " + explanation.group() + ", "
                + explanation.accessClass().name().toLowerCase(Locale.ROOT) + "): " + explanation.level().label() + ". "
                + String.join(" ", explanation.reasons());
    }

    private String waiting() {
        List<ApprovalRequest> pending = approvals.list().stream()
                .filter(request -> request.status() == ApprovalStatus.PENDING)
                .sorted(Comparator.comparing(ApprovalRequest::expiresAt)).toList();
        if (pending.isEmpty()) {
            return "Nothing waits for the owner.";
        }
        String count = pending.size() + " waiting for the owner"
                + (pending.size() > MAX_WAITING ? ", the first " + MAX_WAITING + " to expire:" : ":");
        return UntrustedFrame.render("approval", "waiting requests", count,
                pending.stream().limit(MAX_WAITING).map(this::line).collect(Collectors.joining("\n")),
                UntrustedFrame.MAX_CHARS);
    }

    private String line(ApprovalRequest request) {
        String what = Objects.equals(request.memoryId(), delivery.memoryId()) ? says(approvals.cardFor(request))
                : "from another conversation";
        return "- " + request.id() + " | " + request.toolName() + " | " + what + " | until "
                + request.expiresAt().truncatedTo(ChronoUnit.MINUTES);
    }

    private static String says(MessageCard card) {
        return card.title() + " " + card.lines().getFirst().value();
    }
}
