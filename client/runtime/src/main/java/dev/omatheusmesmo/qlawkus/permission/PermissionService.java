package dev.omatheusmesmo.qlawkus.permission;

import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.approval.ApprovalCards;
import dev.omatheusmesmo.qlawkus.approval.ApprovalGate;
import dev.omatheusmesmo.qlawkus.approval.ApprovalReasons;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.approval.ApprovedExecution;
import dev.omatheusmesmo.qlawkus.approval.OwnerAction;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import io.quarkus.logging.Log;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The only writer of the permission policy. Every surface that changes it (the REST API, the
 * {@code /permissions} chat command, and the console and chat buttons later) is a thin frontend over
 * these methods. Model-facing tools may call only the {@code propose*} methods, which always queue an
 * owner approval request and never apply a change directly.
 *
 * <p>
 * Direct changes are asymmetric. Tightening ({@code allow} to {@code ask}, {@code ask} to {@code deny},
 * {@code allow} to {@code deny}) applies at once for anyone, since being stricter has no risk. Loosening
 * applies at once only for an {@link Actor} that {@linkplain Actor#mayLoosen() may}, which is the
 * authenticated admin; for a chat sender it is recorded as an owner approval request and applied
 * exactly once when the owner decides it, after re-checking that the policy still holds what the
 * request was made against.
 *
 * <p>
 * Proposed changes ({@code proposeCell}, {@code proposeTool}, {@code proposePreset}, {@code proposeReset})
 * never apply directly, even when tightening and regardless of {@link Actor#mayLoosen()}.
 *
 * <p>
 * It is also the only writer of the temporary grants ({@link #grant}, {@link #revoke}, {@link #endConversation}),
 * which live in {@link TemporaryGrants}. Every change of the policy ends them all. A grant never lifts {@code deny}, and the
 * model cannot create or extend
 * one: only an actor that {@linkplain Actor#mayGrant() may grant} can.
 */
@ApplicationScoped
public class PermissionService {

    /** The group name that addresses the operation default row instead of one group. */
    public static final String DEFAULT_GROUP = "default";

    private static final Pattern TOOL_NAME = Pattern.compile("[A-Za-z0-9_.:-]{1,128}");
    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Who is asking, as recorded in the audit log.
     *
     * @param name the identity: an admin API user or a chat account
     * @param channel {@code rest} or the messaging provider
     * @param mayLoosen whether this actor's own authority is enough to loosen the policy
     * @param mayGrant whether this actor's own authority is enough to create or end a temporary grant: the
     *        authenticated admin and the owner's chat account deciding a request, never a model turn or an import
     */
    public record Actor(String name, String channel, boolean mayLoosen, boolean mayGrant) {

        /** An actor read back from a stored change. It never loosens and never grants. */
        public Actor(String name, String channel, boolean mayLoosen) {
            this(name, channel, mayLoosen, false);
        }

        public static Actor admin(String name) {
            return new Actor(name, "rest", true, true);
        }

        /** An archive the owner imports. It is not a decision about each change in it, so it never loosens. */
        public static Actor archive() {
            return new Actor("import", "rest", false, false);
        }

        public static Actor chat(String providerId, String userId) {
            return new Actor("messaging:" + providerId + ":" + userId, providerId, false, true);
        }

        public static Actor model(String conversationId, String channel) {
            String id = conversationId == null || conversationId.isBlank() ? "unknown" : conversationId.strip();
            String resolvedChannel = channel == null || channel.isBlank() ? "agent" : channel.strip();
            return new Actor("model:" + id, resolvedChannel, false, false);
        }
    }

    public enum Status {
        APPLIED,
        UNCHANGED,
        PENDING,
        REJECTED
    }

    /**
     * The result of a requested change.
     *
     * @param requestId the approval request, when the change waits for the owner
     */
    public record Outcome(Status status, String message, String requestId) {
    }

    /** Why a tool is decided the way it is, for the owner. */
    public record Explanation(String tool, String group, AccessClass accessClass, PermissionLevel level,
            List<String> reasons) {
    }

    private record Change(String kind, String target, UnaryOperator<PermissionState> apply, String before,
            String after, String preview, ObjectNode arguments) {
    }

    private sealed interface Preparation permits Prepared, Rejected {
    }

    private record Prepared(Change change, boolean unchanged) implements Preparation {
    }

    private record Rejected(Outcome outcome) implements Preparation {
    }

    private final PermissionPolicy policy;
    private final PermissionStateFile file;
    private final TemporaryGrants grants;
    private final ApprovalGate approvals;
    private final ApprovalReasons approvalReasons;
    private final Clock clock;

    @Inject
    public PermissionService(PermissionPolicy policy, AgentConfig agent, ApprovalGate approvals,
            ApprovalReasons approvalReasons, TemporaryGrants grants) {
        this(policy, new PermissionStateFile(Path.of(agent.state().root(), PermissionStateFile.DIRECTORY_NAME)),
                grants, approvals, approvalReasons, Clock.systemUTC());
    }

    public PermissionService(PermissionPolicy policy, PermissionStateFile file, TemporaryGrants grants,
            ApprovalGate approvals, ApprovalReasons approvalReasons, Clock clock) {
        this.policy = policy;
        this.file = file;
        this.grants = grants;
        this.approvals = approvals;
        this.approvalReasons = approvalReasons;
        this.clock = clock;
    }

    /**
     * Sets one cell, or the operation default when {@code group} is {@value #DEFAULT_GROUP}.
     */
    public synchronized Outcome set(String group, String operation, String level, Actor actor,
            AgentDeliveryContext.Snapshot origin) {
        return handle(prepareCell(group, operation, level), actor, origin, false);
    }

    /** Advances a cell from its live value in the order allow, ask, deny, allow. */
    public synchronized Outcome cycleCell(String group, String operation, Actor actor,
            AgentDeliveryContext.Snapshot origin) {
        Optional<AccessClass> parsedOperation = PermissionConfigReader.parseOperation(operation);
        if (parsedOperation.isEmpty()) {
            return handle(prepareCell(group, operation, null), actor, origin, false);
        }
        String normalizedGroup = group == null ? "" : group.strip().toLowerCase(Locale.ROOT);
        boolean defaultRow = DEFAULT_GROUP.equals(normalizedGroup);
        if (!defaultRow && !policy.matrix().groups().contains(normalizedGroup)) {
            return handle(prepareCell(group, operation, PermissionLevel.ALLOW.label()), actor, origin, false);
        }
        AccessClass accessClass = parsedOperation.get();
        PermissionLevel current = defaultRow ? policy.matrix().operationDefault(accessClass).level()
                : policy.matrix().cell(normalizedGroup, accessClass).level();
        PermissionLevel next = PermissionLevel.values()[(current.ordinal() + 1) % PermissionLevel.values().length];
        return handle(prepareCell(normalizedGroup, operation, next.label()), actor, origin, false);
    }

    /** Proposes setting one cell or operation default; never applies directly. */
    public synchronized Outcome proposeCell(String group, String operation, String level, Actor actor,
            AgentDeliveryContext.Snapshot origin) {
        return handle(prepareCell(group, operation, level), actor, origin, true);
    }

    /** Sets the exception for one tool. */
    public synchronized Outcome setTool(String tool, String level, Actor actor, AgentDeliveryContext.Snapshot origin) {
        return handle(prepareTool(tool, level), actor, origin, false);
    }

    /** Proposes setting the exception for one tool; never applies directly. */
    public synchronized Outcome proposeTool(String tool, String level, Actor actor,
            AgentDeliveryContext.Snapshot origin) {
        return handle(prepareTool(tool, level), actor, origin, true);
    }

    /** Replaces the runtime policy with a preset's operation defaults. */
    public synchronized Outcome applyPreset(String name, Actor actor, AgentDeliveryContext.Snapshot origin) {
        return handle(preparePreset(name), actor, origin, false);
    }

    /** Proposes replacing the runtime policy with a preset's operation defaults; never applies directly. */
    public synchronized Outcome proposePreset(String name, Actor actor, AgentDeliveryContext.Snapshot origin) {
        return handle(preparePreset(name), actor, origin, true);
    }

    /** Drops every runtime change, back to the configuration and the extension suggestions. */
    public synchronized Outcome reset(Actor actor, AgentDeliveryContext.Snapshot origin) {
        return handle(prepareReset(), actor, origin, false);
    }

    /** Proposes dropping every runtime change; never applies directly. */
    public synchronized Outcome proposeReset(Actor actor, AgentDeliveryContext.Snapshot origin) {
        return handle(prepareReset(), actor, origin, true);
    }

    private Preparation prepareCell(String group, String operation, String level) {
        Optional<AccessClass> parsedOperation = PermissionConfigReader.parseOperation(operation);
        Optional<PermissionLevel> parsedLevel = PermissionLevel.parse(level);
        if (parsedOperation.isEmpty()) {
            return new Rejected(rejected("'" + operation
                    + "' is not an operation; use read, create, update, delete, send or execute"));
        }
        if (parsedLevel.isEmpty()) {
            return new Rejected(rejected("'" + level + "' is not a level; use allow, ask or deny"));
        }
        String normalizedGroup = group == null ? "" : group.strip().toLowerCase(Locale.ROOT);
        boolean defaultRow = DEFAULT_GROUP.equals(normalizedGroup);
        if (!defaultRow && !policy.matrix().groups().contains(normalizedGroup)) {
            return new Rejected(rejected("'" + group + "' is not a known group; known groups: "
                    + String.join(", ", policy.matrix().groups()) + ", or '" + DEFAULT_GROUP + "'"));
        }
        AccessClass accessClass = parsedOperation.get();
        PermissionLevel wanted = parsedLevel.get();
        PermissionLevel current = defaultRow
                ? policy.matrix().operationDefault(accessClass).level()
                : policy.matrix().cell(normalizedGroup, accessClass).level();
        String target = normalizedGroup + "." + name(accessClass);
        ObjectNode arguments = JSON.createObjectNode();
        arguments.put("kind", "cell");
        arguments.put("group", normalizedGroup);
        arguments.put("operation", name(accessClass));
        arguments.put("level", wanted.label());
        arguments.put("from", current.label());
        Change change = new Change("cell", target,
                state -> defaultRow ? state.withDefault(accessClass, wanted)
                        : state.withCell(normalizedGroup, accessClass, wanted),
                current.label(), wanted.label(),
                "Permission change: " + target + ": " + current.label() + " -> " + wanted.label(), arguments);
        return new Prepared(change, current == wanted);
    }

    private Preparation prepareTool(String tool, String level) {
        Optional<PermissionLevel> parsedLevel = PermissionLevel.parse(level);
        if (tool == null || !TOOL_NAME.matcher(tool).matches()) {
            return new Rejected(rejected("'" + tool + "' is not a tool name"));
        }
        if (parsedLevel.isEmpty()) {
            return new Rejected(rejected("'" + level + "' is not a level; use allow, ask or deny"));
        }
        PermissionLevel wanted = parsedLevel.get();
        PermissionLevel current = policy.levelOf(tool);
        ObjectNode arguments = JSON.createObjectNode();
        arguments.put("kind", "tool");
        arguments.put("tool", tool);
        arguments.put("level", wanted.label());
        arguments.put("from", current.label());
        Change change = new Change("tool", "tool:" + tool, state -> state.withTool(tool, wanted), current.label(),
                wanted.label(), "Permission change: tool " + tool + ": " + current.label() + " -> " + wanted.label(),
                arguments);
        return new Prepared(change, current == wanted);
    }

    private Preparation preparePreset(String name) {
        Optional<Map<AccessClass, PermissionLevel>> levels = PermissionPresets.find(name);
        if (levels.isEmpty()) {
            return new Rejected(rejected("'" + name + "' is not a preset; use "
                    + String.join(", ", PermissionPresets.names())));
        }
        String presetName = name.strip().toLowerCase(Locale.ROOT);
        PermissionState before = policy.runtime();
        ObjectNode arguments = JSON.createObjectNode();
        arguments.put("kind", "preset");
        arguments.put("preset", presetName);
        arguments.put("revision", before.revision());
        Change change = new Change("preset", "preset", state -> state.withPreset(presetName, levels.get()),
                describe(before), presetName, "Permission change: apply the " + presetName + " preset", arguments);
        return new Prepared(change, false);
    }

    private Preparation prepareReset() {
        PermissionState before = policy.runtime();
        ObjectNode arguments = JSON.createObjectNode();
        arguments.put("kind", "reset");
        arguments.put("revision", before.revision());
        Change change = new Change("reset", "reset", PermissionState::cleared, describe(before), "defaults",
                "Permission change: reset every runtime change", arguments);
        return new Prepared(change, before.isEmpty());
    }

    private Outcome handle(Preparation preparation, Actor actor, AgentDeliveryContext.Snapshot origin,
            boolean proposalOnly) {
        return switch (preparation) {
            case Rejected rejected -> rejected.outcome();
            case Prepared prepared -> submit(prepared.change(), actor, origin, prepared.unchanged(), proposalOnly);
        };
    }

    /**
     * Applies a change the owner approved. It re-checks that the policy still holds what the request was
     * made against and throws when it does not, so a stale approval changes nothing.
     */
    public synchronized String applyApproved(ApprovalRequest request) {
        JsonNode arguments;
        try {
            arguments = JSON.readTree(request.arguments());
        } catch (JacksonException e) {
            throw new IllegalStateException("the stored change cannot be read");
        }
        Actor proposer = new Actor(arguments.path("actor").asString(null), arguments.path("channel").asString(null), false);
        Change change = rebuild(arguments);
        if (arguments.has("from")) {
            String now = currentLabel(arguments);
            if (!now.equals(arguments.path("from").asString(""))) {
                throw new IllegalStateException("the policy changed since this was asked (it is now " + now
                        + ", it was " + arguments.path("from").asString("") + "); ask again");
            }
        } else if (arguments.path("revision").asLong(-1) != policy.runtime().revision()) {
            throw new IllegalStateException("the policy changed since this was asked; ask again");
        }
        apply(change, proposer, request.decidedBy(), request.id());
        return change.preview().replaceFirst("^Permission change: ", "Applied: ");
    }

    /** Why the tool is decided the way it is. */
    public Explanation explain(String tool) {
        PermissionMatrix.ToolResolution resolution = policy.resolve(tool);
        List<String> reasons = new ArrayList<>();
        reasons.add(resolution.decision().basis().substring(0, 1).toUpperCase(Locale.ROOT)
                + resolution.decision().basis().substring(1) + ": " + resolution.level().label() + ".");
        PermissionLevel level = resolution.level();
        Optional<String> legacy = approvalReasons.reasonFor(tool);
        if (legacy.isPresent() && level == PermissionLevel.ALLOW) {
            level = PermissionLevel.ASK;
            reasons.add("It still asks because it is " + legacy.get() + ".");
        } else if (legacy.isPresent()) {
            reasons.add("It is also " + legacy.get() + ".");
        }
        if (policy.matrix().registry().find(tool).isEmpty()) {
            if (resolution.dynamicSource().isPresent()) {
                reasons.add("Classified dynamically from " + resolution.dynamicSource().get()
                        + " as " + name(resolution.accessClass()) + ".");
            } else {
                reasons.add("No build-time class is known for it (a remote tool, for example), so it is treated as execute.");
            }
        }
        return new Explanation(tool, resolution.group(), resolution.accessClass(), level, List.copyOf(reasons));
    }

    /** What the owner changed on top of the configuration, in the layout of {@link PermissionStateFile}. */
    public ObjectNode changesByTheOwner() {
        return PermissionStateFile.tree(policy.runtime());
    }

    /** The same as {@link #changesByTheOwner} as data. */
    public PermissionState changes() {
        return policy.runtime();
    }

    /** The whole matrix as it stands now. */
    public PermissionOverview overview() {
        PermissionMatrix matrix = policy.matrix();
        Map<AccessClass, PermissionOverview.Cell> defaults = new EnumMap<>(AccessClass.class);
        List<PermissionOverview.Group> groups = new ArrayList<>();
        for (AccessClass operation : AccessClass.values()) {
            PermissionMatrix.Decision decision = matrix.operationDefault(operation);
            defaults.put(operation, new PermissionOverview.Cell(decision.level(), decision.basis(), 0));
        }
        for (String group : matrix.groups()) {
            Map<AccessClass, PermissionOverview.Cell> cells = new EnumMap<>(AccessClass.class);
            for (AccessClass operation : AccessClass.values()) {
                PermissionMatrix.Decision decision = matrix.cell(group, operation);
                cells.put(operation, new PermissionOverview.Cell(decision.level(), decision.basis(),
                        matrix.toolCount(group, operation)));
            }
            groups.add(new PermissionOverview.Group(group, cells));
        }
        Map<String, PermissionLevel> tools = new TreeMap<>(policy.runtime().tools());
        policy.configured().tools().forEach(tools::putIfAbsent);
        return new PermissionOverview(policy.runtime().preset() != null ? policy.runtime().preset()
                : policy.configured().preset(), defaults, groups, tools);
    }

    /** The tools that wait for the owner although the matrix allows them, in name order. */
    public List<String> askedDespiteTheMatrix() {
        return policy.matrix().tools().stream()
                .filter(tool -> policy.levelOf(tool) == PermissionLevel.ALLOW && approvalReasons.reasonFor(tool).isPresent())
                .toList();
    }

    /** Every recorded change, newest first. */
    public List<PermissionAuditEntry> audit() {
        return grants.audit().list();
    }

    /**
     * Creates a grant that lets later calls of {@code tool} in {@code conversation} run without a card until it
     * expires. A model turn and an imported archive are refused, and so is a denied tool, an owner action and a
     * conversation nobody watches.
     */
    public synchronized Outcome grant(String tool, String conversation, Actor actor, String requestId) {
        if (!actor.mayGrant()) {
            return rejected("only the owner deciding a request, or the admin API, can create a temporary grant");
        }
        Optional<String> refusal = refusal(tool, conversation);
        if (refusal.isPresent()) {
            return rejected(refusal.get());
        }
        return grants.add(tool, conversation, actor.name(), actor.channel(), requestId)
                .map(grant -> new Outcome(Status.APPLIED,
                        "Later calls of " + tool + " in this conversation run without asking. "
                                + ApprovalCards.grantLabel(grants.lifetime()) + ".",
                        null))
                .orElseGet(() -> rejected("temporary grants are off (qlawkus.approval.grant-duration is 0)"));
    }

    /** Ends the grant with this id, so the tool asks again. */
    public synchronized Outcome revoke(String id, Actor actor) {
        if (!actor.mayGrant()) {
            return rejected("only the owner deciding a request, or the admin API, can end a temporary grant");
        }
        return grants.revoke(id, actor.name(), actor.channel())
                .map(grant -> new Outcome(Status.APPLIED, "Later calls of " + grant.tool() + " ask again.", null))
                .orElseGet(() -> rejected("no temporary grant has that id"));
    }

    /** Ends every grant of a conversation that was reset or closed. */
    public void endConversation(String memoryId) {
        int ended = grants.drop(memoryId);
        if (ended > 0) {
            Log.infof("Ended %d temporary grant(s) of conversation %s", ended, memoryId);
        }
    }

    /** Whether a grant may be made for this tool in this conversation, besides who asks. */
    public boolean grantable(String tool, String conversation) {
        return grants.enabled() && refusal(tool, conversation).isEmpty();
    }

    /** Every grant in force, oldest first. */
    public List<TemporaryGrants.Grant> grants() {
        return grants.active();
    }

    /** Every recorded call that ran under a grant, newest first. */
    public List<PermissionAuditEntry> grantUses() {
        return grants.uses();
    }

    /** Whether the two sessions have an active grant to message each other in either direction. */
    public boolean allowsSessionPair(String first, String second) {
        if (first == null || first.isBlank() || second == null || second.isBlank() || first.strip().equals(second.strip())) {
            return false;
        }
        return policy.runtime().sessionPairs().contains(SessionPair.of(first, second));
    }

    /** Every granted session pair, sorted. */
    public List<SessionPair> sessionPairs() {
        return List.copyOf(policy.runtime().sessionPairs());
    }

    /**
     * Records a bidirectional grant between two sessions. Only allowed while running an owner-approved call.
     */
    public synchronized void grantSessionPair(String first, String second, String actor, String channel) {
        if (!ApprovedExecution.active()) {
            throw new IllegalStateException("A session pair may only be granted inside an approved execution.");
        }
        SessionPair pair = SessionPair.of(first, second);
        PermissionState current = policy.runtime();
        if (current.sessionPairs().contains(pair)) {
            return;
        }
        PermissionState next = current.withSessionPair(pair);
        file.save(next);
        policy.install(next);
        recordSessionPairAudit(actor, channel, pair, "none", "granted");
    }

    /** Revokes a session pair grant, so the next message between the pair asks again. */
    public synchronized Outcome revokeSessionPair(String first, String second, Actor actor) {
        if (!actor.mayGrant()) {
            return rejected("only the owner deciding a request, or the admin API, can revoke a session pair");
        }
        SessionPair pair;
        try {
            pair = SessionPair.of(first, second);
        } catch (IllegalArgumentException e) {
            return rejected(e.getMessage());
        }
        PermissionState current = policy.runtime();
        if (!current.sessionPairs().contains(pair)) {
            return rejected("no session pair grant exists for those sessions");
        }
        PermissionState next = current.withoutSessionPair(pair);
        file.save(next);
        policy.install(next);
        recordSessionPairAudit(actor.name(), actor.channel(), pair, "granted", "revoked");
        return new Outcome(Status.APPLIED,
                "Future messages between " + pair.first() + " and " + pair.second() + " ask again.", null);
    }

    /** Removes every session pair grant involving a closed or expired session. */
    public synchronized void closeSession(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        PermissionState current = policy.runtime();
        List<SessionPair> removed = current.sessionPairs().stream()
                .filter(pair -> pair.involves(sessionId))
                .toList();
        if (removed.isEmpty()) {
            return;
        }
        PermissionState next = current.withoutSessionPairsInvolving(sessionId);
        file.save(next);
        policy.install(next);
        removed.forEach(pair -> recordSessionPairAudit("system", "session", pair, "granted", "closed"));
    }

    private void recordSessionPairAudit(String actor, String channel, SessionPair pair, String before, String after) {
        String target = "session-pair:" + pair.first() + " <-> " + pair.second();
        try {
            grants.audit().append(new PermissionAuditEntry(clock.instant(), actor, channel, target, before, after,
                    null, null));
        } catch (RuntimeException e) {
            Log.errorf(e, "The session pair change %s was applied but could not be written to the audit log", target);
        }
    }

    private Optional<String> refusal(String tool, String conversation) {
        if (tool == null || !TOOL_NAME.matcher(tool).matches() || tool.startsWith(OwnerAction.PREFIX)) {
            return Optional.of("'" + tool + "' is not a tool name");
        }
        if (conversation == null || conversation.isBlank() || ConversationId.isUnattended(conversation)) {
            return Optional.of("a temporary grant needs a conversation somebody watches");
        }
        if (policy.levelOf(tool) == PermissionLevel.DENY) {
            return Optional.of("tool " + tool + " is denied, and a grant never lifts deny");
        }
        return Optional.empty();
    }

    private Outcome submit(Change change, Actor actor, AgentDeliveryContext.Snapshot origin, boolean unchanged,
            boolean proposalOnly) {
        if (unchanged) {
            return new Outcome(Status.UNCHANGED, "Nothing to change: " + change.target() + " is already "
                    + change.after() + ".", null);
        }
        PermissionState candidate = change.apply().apply(policy.runtime());
        boolean loosens = loosens(policy.matrix(), policy.matrixFor(candidate));
        if (!proposalOnly && (actor.mayLoosen() || !loosens)) {
            apply(change, actor, null, null);
            return new Outcome(Status.APPLIED, change.target() + ": " + change.before() + " -> " + change.after()
                    + ".", null);
        }
        ObjectNode arguments = change.arguments().deepCopy();
        arguments.put("actor", actor.name());
        arguments.put("channel", actor.channel());
        try {
            Optional<String> id = approvals.requestOwnerAction(PermissionChangeAction.ACTION_NAME,
                    JSON.writeValueAsString(arguments), change.preview(), origin);
            String summary = change.preview().replaceFirst("^Permission change: ", "");
            String reason = loosens
                    ? summary + " loosens the policy, so it needs the owner's approval"
                    : summary + " needs the owner's approval";
            return id.map(requestId -> new Outcome(Status.PENDING, reason, requestId))
                    .orElseGet(() -> rejected("too many requests are already waiting for the owner"));
        } catch (JacksonException e) {
            return rejected("the change could not be recorded");
        }
    }

    private void apply(Change change, Actor actor, String approvedBy, String requestId) {
        PermissionState next = change.apply().apply(policy.runtime());
        file.save(next);
        policy.install(next);
        grants.dropAll();
        Log.infof("Permission change by %s via %s: %s %s -> %s", actor.name(), actor.channel(), change.target(),
                change.before(), change.after());
        try {
            grants.audit().append(new PermissionAuditEntry(clock.instant(), actor.name(), actor.channel(),
                    change.target(),
                    change.before(), change.after(), approvedBy, requestId));
        } catch (RuntimeException e) {
            Log.errorf(e, "The permission change %s was applied but could not be written to the audit log",
                    change.target());
        }
    }

    private Change rebuild(JsonNode arguments) {
        String kind = arguments.path("kind").asString("");
        PermissionLevel wanted = PermissionLevel.parse(arguments.path("level").asString(null)).orElse(null);
        String from = arguments.path("from").asString(null);
        switch (kind) {
            case "cell" -> {
                AccessClass operation = PermissionConfigReader.parseOperation(arguments.path("operation").asString(null))
                        .orElseThrow(() -> new IllegalStateException("the stored change names an unknown operation"));
                String group = arguments.path("group").asString("");
                boolean defaultRow = DEFAULT_GROUP.equals(group);
                requireLevel(wanted);
                return new Change(kind, group + "." + name(operation),
                        state -> defaultRow ? state.withDefault(operation, wanted)
                                : state.withCell(group, operation, wanted),
                        from, wanted.label(), "Permission change: " + group + "." + name(operation) + ": " + from
                                + " -> " + wanted.label(),
                        null);
            }
            case "tool" -> {
                String tool = arguments.path("tool").asString("");
                requireLevel(wanted);
                return new Change(kind, "tool:" + tool, state -> state.withTool(tool, wanted), from, wanted.label(),
                        "Permission change: tool " + tool + ": " + from + " -> " + wanted.label(), null);
            }
            case "preset" -> {
                String preset = arguments.path("preset").asString("");
                Map<AccessClass, PermissionLevel> levels = PermissionPresets.find(preset)
                        .orElseThrow(() -> new IllegalStateException("the stored change names an unknown preset"));
                return new Change(kind, "preset", state -> state.withPreset(preset, levels), describe(policy.runtime()),
                        preset, "Permission change: apply the " + preset + " preset", null);
            }
            case "reset" -> {
                return new Change(kind, "reset", PermissionState::cleared, describe(policy.runtime()), "defaults",
                        "Permission change: reset every runtime change", null);
            }
            default -> throw new IllegalStateException("the stored change is of an unknown kind");
        }
    }

    private String currentLabel(JsonNode arguments) {
        if ("tool".equals(arguments.path("kind").asString(""))) {
            return policy.levelOf(arguments.path("tool").asString("")).label();
        }
        String group = arguments.path("group").asString("");
        AccessClass operation = PermissionConfigReader.parseOperation(arguments.path("operation").asString(""))
                .orElseThrow(() -> new IllegalStateException("the stored change names an unknown operation"));
        return (DEFAULT_GROUP.equals(group) ? policy.matrix().operationDefault(operation)
                : policy.matrix().cell(group, operation)).level().label();
    }

    private static void requireLevel(PermissionLevel level) {
        if (level == null) {
            throw new IllegalStateException("the stored change names an unknown level");
        }
    }

    private static boolean loosens(PermissionMatrix before, PermissionMatrix after) {
        Set<String> groups = new HashSet<>(before.groups());
        groups.addAll(after.groups());
        for (String group : groups) {
            for (AccessClass operation : AccessClass.values()) {
                if (before.cell(group, operation).level().isStricterThan(after.cell(group, operation).level())) {
                    return true;
                }
            }
        }
        for (AccessClass operation : AccessClass.values()) {
            if (before.operationDefault(operation).level().isStricterThan(after.operationDefault(operation).level())) {
                return true;
            }
        }
        Set<String> tools = new HashSet<>(before.tools());
        tools.addAll(after.tools());
        return tools.stream().anyMatch(tool -> before.resolve(tool).level().isStricterThan(after.resolve(tool).level()));
    }

    private static String describe(PermissionState state) {
        return state.preset() != null ? state.preset() : state.isEmpty() ? "defaults" : "custom";
    }

    private static String name(AccessClass operation) {
        return operation.name().toLowerCase(Locale.ROOT);
    }

    private static Outcome rejected(String message) {
        return new Outcome(Status.REJECTED, message, null);
    }
}
