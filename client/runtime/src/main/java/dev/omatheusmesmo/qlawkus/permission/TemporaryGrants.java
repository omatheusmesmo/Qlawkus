package dev.omatheusmesmo.qlawkus.permission;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.approval.ApprovalConfig;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.guard.OutsideContent;
import io.quarkus.logging.Log;

/**
 * The temporary grants in force, in memory: a grant lets later calls of one tool in one conversation run without
 * a card until it expires. Only {@link PermissionService} creates, revokes or ends one; the tool chain reads them
 * through {@link TemporaryGrantCoverage}. Expiry is checked against the clock on every read, so nothing needs a
 * timer and a restart forgets every grant.
 *
 * <p>
 * The creation and the end of a grant are recorded in the policy audit log. Every call that runs under one is
 * recorded in a log of its own, so a run of calls cannot push the owner's policy changes out of it.
 */
@ApplicationScoped
public class TemporaryGrants implements TemporaryGrantCoverage {

    private static final String USES_FILE = "grant-uses.json";

    /**
     * One grant.
     *
     * @param id what the admin API addresses to revoke it
     * @param tool the tool whose calls it covers, by the name the model sees
     * @param conversation the conversation it is limited to
     * @param expiresAt when it stops covering anything
     * @param grantedBy who granted it
     * @param channel where it was granted: {@code rest} or the messaging provider
     * @param requestId the approval request whose decision created it
     */
    public record Grant(String id, String tool, String conversation, Instant expiresAt, String grantedBy,
            String channel, String requestId) {
    }

    private final PermissionAuditLog audit;
    private final PermissionAuditLog uses;
    private final ToolPermissions permissions;
    private final Clock clock;
    private final Duration grantFor;
    private final Predicate<String> askedByTheOwner;
    private final Map<String, Grant> grants = new LinkedHashMap<>();

    @Inject
    public TemporaryGrants(AgentConfig agent, PermissionsConfig config, ApprovalConfig approval,
            ToolPermissions permissions, OutsideContent outside) {
        this(new PermissionAuditLog(Path.of(agent.state().root(), PermissionStateFile.DIRECTORY_NAME),
                config.auditRetention()), Clock.systemUTC(), ApprovalConfig.grantFor(approval).orElse(Duration.ZERO),
                permissions, outside::askedByTheOwner);
    }

    /**
     * @param askedByTheOwner whether the owner wrote the last message of a conversation
     */
    public TemporaryGrants(PermissionAuditLog audit, Clock clock, Duration grantFor, ToolPermissions permissions,
            Predicate<String> askedByTheOwner) {
        this.askedByTheOwner = askedByTheOwner;
        this.audit = audit;
        this.uses = audit.sibling(USES_FILE);
        this.permissions = permissions;
        this.clock = clock;
        this.grantFor = grantFor;
    }

    /**
     * Never for a tool the policy denies, and never when someone other than the owner wrote the last message: a guest
     * in the chat must not use what the owner allowed.
     */
    @Override
    public synchronized boolean covers(String toolName, String conversation) {
        Instant now = clock.instant();
        expire(now);
        if (toolName == null || conversation == null || permissions.levelOf(toolName) == PermissionLevel.DENY) {
            return false;
        }
        Optional<Grant> covering = grants.values().stream()
                .filter(grant -> grant.tool().equals(toolName) && grant.conversation().equals(conversation))
                .findFirst();
        if (covering.isEmpty() || !askedByTheOwner.test(conversation)) {
            return false;
        }
        Grant used = covering.get();
        record(uses, entry(now, used, used.grantedBy(), used.channel(), "used"));
        return true;
    }

    /** Every grant in force, oldest first. */
    public synchronized List<Grant> active() {
        expire(clock.instant());
        return List.copyOf(grants.values());
    }

    /** Every recorded call that ran under a grant, newest first. */
    public synchronized List<PermissionAuditEntry> uses() {
        return uses.list();
    }

    /** Whether grants are on at all. */
    synchronized boolean enabled() {
        return !grantFor.isZero() && !grantFor.isNegative();
    }

    /** How long a grant made now lasts. */
    synchronized Duration lifetime() {
        return grantFor;
    }

    /** Creates the grant for {@code tool} in {@code conversation}, replacing one that already covers both. */
    synchronized Optional<Grant> add(String tool, String conversation, String grantedBy, String channel,
            String requestId) {
        if (!enabled()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        expire(now);
        grants.values().removeIf(grant -> grant.tool().equals(tool) && grant.conversation().equals(conversation));
        Grant grant = new Grant(UUID.randomUUID().toString(), tool, conversation, now.plus(grantFor), grantedBy, channel,
                requestId);
        grants.put(grant.id(), grant);
        record(audit, entry(now, grant, grantedBy, channel, "granted"));
        return Optional.of(grant);
    }

    /** Ends the grant with this id, or empty when none has it. */
    synchronized Optional<Grant> revoke(String id, String actor, String channel) {
        Instant now = clock.instant();
        expire(now);
        Grant grant = grants.remove(id);
        if (grant != null) {
            record(audit, entry(now, grant, actor, channel, "revoked"));
        }
        return Optional.ofNullable(grant);
    }

    /** Ends every grant of a conversation that was reset or closed, and says how many there were. */
    synchronized int drop(String conversation) {
        return end(grant -> grant.conversation().equals(conversation));
    }

    /** Ends every grant, because the policy they were made under is no longer the one in force. */
    synchronized int dropAll() {
        return end(grant -> true);
    }

    private int end(Predicate<Grant> which) {
        Instant now = clock.instant();
        expire(now);
        List<Grant> ended = grants.values().stream().filter(which).toList();
        ended.forEach(grant -> {
            grants.remove(grant.id());
            record(audit, entry(now, grant, grant.grantedBy(), grant.channel(), "ended"));
        });
        return ended.size();
    }

    /** The policy audit log, which {@link PermissionService} writes its own changes to. */
    PermissionAuditLog audit() {
        return audit;
    }

    private void expire(Instant now) {
        List<Grant> expired = grants.values().stream().filter(grant -> !grant.expiresAt().isAfter(now)).toList();
        expired.forEach(grant -> {
            grants.remove(grant.id());
            record(audit, entry(grant.expiresAt(), grant, grant.grantedBy(), grant.channel(), "expired"));
        });
    }

    private static PermissionAuditEntry entry(Instant at, Grant grant, String actor, String channel, String after) {
        String before = "granted".equals(after) ? "none" : "granted";
        return new PermissionAuditEntry(at, actor, channel, target(grant), before, after, grant.grantedBy(),
                grant.requestId());
    }

    private static String target(Grant grant) {
        return "grant:" + grant.tool() + " in " + grant.conversation();
    }

    private static void record(PermissionAuditLog log, PermissionAuditEntry entry) {
        try {
            log.append(entry);
        } catch (RuntimeException e) {
            Log.errorf(e, "A temporary grant was applied in memory but not written to the audit log: %s",
                    entry.target());
        }
    }
}
