package dev.omatheusmesmo.qlawkus.messaging.approval;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovalService;
import dev.omatheusmesmo.qlawkus.messaging.MessagingMessage;
import dev.omatheusmesmo.qlawkus.permission.PermissionService;

/**
 * The {@code /approve <id>} and {@code /deny <id>} commands. They are handled before the model sees the
 * message, so the model has no path to them: the text it writes is never parsed as a decision.
 *
 * <p>
 * The sender must pass the same allowlist as every other message. The decision is attributed to the
 * sender, so the record says which chat account made it.
 *
 * <p>
 * {@code /approve <id> grant} approves one request and asks {@link PermissionService} for a temporary grant
 * for its tool in its conversation.
 */
@ApplicationScoped
public class ApprovalCommands {

    static final int MAX_IDS = 12;

    private static final Pattern COMMAND = Pattern.compile("/(approve|deny)((?:\\s++\\S++)*+)", Pattern.CASE_INSENSITIVE);
    private static final String USAGE = "Usage: /approve <id>, /approve <id> grant or /deny <id>.";
    private static final String UNKNOWN_BATCH = "That group of requests is no longer tracked, which happens after a "
            + "restart. Decide each request with /approve <id> or /deny <id>.";

    private final ApprovalService approvals;
    private final ApprovalBatches batches;
    private final PermissionService permissions;

    @Inject
    public ApprovalCommands(ApprovalService approvals, ApprovalBatches batches, PermissionService permissions) {
        this.approvals = approvals;
        this.batches = batches;
        this.permissions = permissions;
    }

    /** For a caller with no container: the batches live in this instance alone. */
    public ApprovalCommands(ApprovalService approvals, PermissionService permissions) {
        this(approvals, new ApprovalBatches(), permissions);
    }

    public static boolean isCommand(String text) {
        return text != null && COMMAND.matcher(text.strip()).matches();
    }

    /**
     * Carries out the command, or refuses it. Authorization is checked here as well as by the caller, so
     * a path that reaches this method without going through the orchestrator still cannot decide.
     */
    public String handle(MessagingMessage message, Predicate<MessagingMessage> authorized) {
        if (!authorized.test(message)) {
            return "Not authorized.";
        }
        Matcher command = COMMAND.matcher(message.text().strip());
        if (!command.matches()) {
            return USAGE;
        }
        String verb = command.group(1).toLowerCase(Locale.ROOT);
        boolean approve = "approve".equals(verb);
        List<String> tokens = command.group(2).isBlank() ? List.of() : List.of(command.group(2).strip().split("\\s+"));
        PermissionService.Actor owner = PermissionService.Actor.chat(message.providerId(), message.userId());
        if (approve && grantsOne(tokens)) {
            return decideOne(tokens.get(0), true, true, owner);
        }
        Optional<List<String>> ids = idsOf(tokens);
        if (ids.isEmpty()) {
            return tokens.size() == 2 && ApprovalCallbacks.BATCH.equalsIgnoreCase(tokens.get(0)) ? UNKNOWN_BATCH : USAGE;
        }
        if (ids.get().size() == 1) {
            return decideOne(ids.get().get(0), approve, false, owner);
        }
        return decideMany(ids.get(), approve, owner.name());
    }

    private static boolean grantsOne(List<String> tokens) {
        return tokens.size() == 2 && ApprovalCallbacks.GRANT.equalsIgnoreCase(tokens.get(1))
                && ApprovalRequest.isValidId(tokens.get(0));
    }

    private Optional<List<String>> idsOf(List<String> tokens) {
        if (tokens.size() == 2 && ApprovalCallbacks.BATCH.equalsIgnoreCase(tokens.get(0))) {
            List<String> members = ApprovalRequest.isValidId(tokens.get(1)) ? batches.members(tokens.get(1)) : List.of();
            return members.isEmpty() ? Optional.empty() : Optional.of(members);
        }
        if (tokens.isEmpty() || tokens.size() > MAX_IDS || !tokens.stream().allMatch(ApprovalRequest::isValidId)) {
            return Optional.empty();
        }
        return Optional.of(tokens.stream().distinct().toList());
    }

    private String decideOne(String id, boolean approve, boolean grant, PermissionService.Actor owner) {
        ApprovalService.Decision decision = approve ? approvals.approve(id, owner.name())
                : approvals.deny(id, owner.name());
        if (!decision.accepted()) {
            return decision.message();
        }
        String reply = approve ? "Approved request " + id + "." : "Denied request " + id + ".";
        if (!grant) {
            return reply;
        }
        ApprovalRequest request = decision.request();
        return reply + " " + permissions.grant(request.toolName(), request.memoryId(), owner, id).message();
    }

    private String decideMany(List<String> ids, boolean approve, String actor) {
        List<ApprovalService.Decision> decisions = approve
                ? ids.stream().map(id -> approvals.approve(id, actor)).toList()
                : approvals.denyBatch(ids, actor);
        List<String> refused = decisions.stream().filter(decision -> !decision.accepted())
                .map(ApprovalService.Decision::message).toList();
        String verb = approve ? "Approved" : "Denied";
        int done = ids.size() - refused.size();
        if (refused.isEmpty()) {
            return verb + " " + ids.size() + " requests.";
        }
        return verb + " " + done + " of " + ids.size() + " requests.\n" + String.join("\n", refused);
    }
}
