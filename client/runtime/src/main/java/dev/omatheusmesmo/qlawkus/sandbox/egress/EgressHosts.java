package dev.omatheusmesmo.qlawkus.sandbox.egress;

import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.approval.ApprovalGate;
import dev.omatheusmesmo.qlawkus.approval.ApprovalRequest;
import dev.omatheusmesmo.qlawkus.config.AgentConfig;
import dev.omatheusmesmo.qlawkus.permission.PermissionAuditEntry;
import dev.omatheusmesmo.qlawkus.permission.PermissionAuditLog;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Actor;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Outcome;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Status;
import dev.omatheusmesmo.qlawkus.permission.PermissionsConfig;
import io.quarkus.logging.Log;

/**
 * The hosts commands can reach: the configured ones, with what the owner added and took away since. It is the only
 * writer of that list. The owner changes it at once, and the model can only {@linkplain #propose ask} for a host.
 */
@ApplicationScoped
public class EgressHosts {

    private static final String ALLOW = "qlawkus.sandbox.egress.allow";

    private static final int LONGEST_REASON = 200;

    private static final Outcome NO_LIST = new Outcome(Status.REJECTED,
            "commands reach every host, because qlawkus.sandbox.egress.mode is open", null);

    private static final ObjectMapper JSON = new ObjectMapper();

    private final EgressConfig config;

    private final EgressHostsFile file;

    private final PermissionAuditLog audit;

    private final ApprovalGate approvals;

    private final Clock clock;

    private Optional<EgressHostsFile.Changes> loaded = Optional.empty();

    private volatile EgressAllowlist allowed = EgressAllowlist.of(ALLOW, List.of());

    /** A host of the list, and whether the configuration names it or the owner added it. */
    public record Listed(String host, boolean configured) {
    }

    @Inject
    public EgressHosts(EgressConfig config, AgentConfig agent, PermissionsConfig permissions, ApprovalGate approvals) {
        this(config, Path.of(agent.state().root(), EgressHostsFile.DIRECTORY_NAME), permissions.auditRetention(),
                approvals, Clock.systemUTC());
    }

    EgressHosts(EgressConfig config, Path directory, int auditRetention, ApprovalGate approvals, Clock clock) {
        this.config = config;
        this.file = new EgressHostsFile(directory);
        this.audit = new PermissionAuditLog(directory, auditRetention);
        this.approvals = approvals;
        this.clock = clock;
    }

    /**
     * Reads the list, once at the start. Until then, and when the mode is open, nothing can be changed.
     *
     * @throws IllegalArgumentException when an entry is not a host
     */
    synchronized void load() {
        EgressAllowlist.of(ALLOW, config.allow());
        install(file.load());
    }

    boolean allows(String host, int port) {
        return allowed.allows(host, port);
    }

    /** The list, the configured hosts first. Empty when the mode is open, which has none. */
    public synchronized List<Listed> list() {
        if (loaded.isEmpty()) {
            return List.of();
        }
        Set<String> configured = configured();
        return hosts(changes()).stream().map(host -> new Listed(host, configured.contains(host))).toList();
    }

    /** Every change, newest first. */
    public List<PermissionAuditEntry> audit() {
        return audit.list();
    }

    /** Adds a host at once. Only for a surface of the owner. */
    public synchronized Outcome add(String host, Actor owner) {
        return switch (check(host)) {
            case Refused(Outcome outcome) -> outcome;
            case Host(String name) -> {
                change(name, changes().with(name, configured()), owner, "refused", "allowed", null, null);
                yield new Outcome(Status.APPLIED, "Commands can reach " + name + ".", null);
            }
        };
    }

    /** Takes a host off the list at once. A connection that is already open stays open. */
    public synchronized Outcome remove(String host, Actor owner) {
        if (loaded.isEmpty()) {
            return NO_LIST;
        }
        String name = EgressAllowlist.normalize(host == null ? "" : host);
        if (!hosts(changes()).contains(name)) {
            return new Outcome(Status.REJECTED, "'" + name + "' is not on the list", null);
        }
        change(name, changes().without(name, configured()), owner, "allowed", "refused", null, null);
        return new Outcome(Status.APPLIED, "Commands no longer reach " + name + ".", null);
    }

    /** Asks the owner for a host. Changes nothing until the owner approves it. */
    public synchronized Outcome propose(String host, String reason, Actor model, AgentDeliveryContext.Snapshot origin) {
        return switch (check(host)) {
            case Refused(Outcome outcome) -> outcome;
            case Host(String name) -> {
                try {
                    String arguments = JSON.writeValueAsString(JSON.createObjectNode().put("host", name)
                            .put("actor", model.name()).put("channel", model.channel()));
                    Optional<String> request = approvals.requestOwnerAction(EgressHostAction.ACTION_NAME, arguments,
                            preview(name, reason), origin);
                    yield request.map(id -> new Outcome(Status.PENDING, name + " needs the owner's approval", id))
                            .orElseGet(() -> new Outcome(Status.REJECTED,
                                    "too many requests are already waiting for the owner", null));
                } catch (JsonProcessingException e) {
                    yield new Outcome(Status.REJECTED, "the request could not be recorded", null);
                }
            }
        };
    }

    /** Adds the host of a request the owner approved. */
    synchronized String applyApproved(ApprovalRequest request) {
        JsonNode arguments;
        try {
            arguments = JSON.readTree(request.arguments());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("the stored request cannot be read");
        }
        return switch (check(arguments.path("host").asText())) {
            case Refused(Outcome outcome) when outcome.status() == Status.UNCHANGED -> outcome.message();
            case Refused(Outcome outcome) -> throw new IllegalStateException(outcome.message());
            case Host(String name) -> {
                Actor asked = new Actor(arguments.path("actor").asText(), arguments.path("channel").asText(), false);
                change(name, changes().with(name, configured()), asked, "refused", "allowed", request.decidedBy(),
                        request.id());
                yield "Commands can reach " + name + ".";
            }
        };
    }

    private sealed interface Checked permits Host, Refused {
    }

    private record Host(String name) implements Checked {
    }

    private record Refused(Outcome outcome) implements Checked {
    }

    private Checked check(String host) {
        if (loaded.isEmpty()) {
            return new Refused(NO_LIST);
        }
        String name = EgressAllowlist.normalize(host == null ? "" : host);
        if (!EgressAllowlist.isEntry(name)) {
            return new Refused(new Outcome(Status.REJECTED, "'" + name + "' is not a host; write a name such as "
                    + "example.com, *.example.com or example.com:8443", null));
        }
        if (hosts(changes()).contains(name)) {
            return new Refused(new Outcome(Status.UNCHANGED, "Commands can already reach " + name + ".", null));
        }
        return new Host(name);
    }

    private void change(String host, EgressHostsFile.Changes next, Actor actor, String before, String after,
            String approvedBy, String requestId) {
        file.save(next);
        install(next);
        Log.infof("Network list change by %s via %s: %s %s -> %s", actor.name(), actor.channel(), host, before, after);
        try {
            audit.append(new PermissionAuditEntry(clock.instant(), actor.name(), actor.channel(), "host " + host, before,
                    after, approvedBy, requestId));
        } catch (RuntimeException e) {
            Log.errorf(e, "The change of %s was applied but could not be written to the audit log", host);
        }
    }

    private void install(EgressHostsFile.Changes next) {
        allowed = EgressAllowlist.of(ALLOW, hosts(next));
        loaded = Optional.of(next);
    }

    private EgressHostsFile.Changes changes() {
        return loaded.orElseThrow();
    }

    private Set<String> hosts(EgressHostsFile.Changes changed) {
        Set<String> hosts = configured();
        hosts.removeAll(changed.removed());
        hosts.addAll(changed.added());
        return hosts;
    }

    private Set<String> configured() {
        Set<String> configured = new LinkedHashSet<>();
        config.allow().forEach(host -> configured.add(EgressAllowlist.normalize(host)));
        return configured;
    }

    /** The reason is the model's own words, so it stands in quotes, on one line and short. */
    private static String preview(String host, String reason) {
        String what = "Let commands connect to " + (host.startsWith("*.") ? "every name below " + host.substring(2) : host)
                + ". They could then also send data there.";
        String said = reason == null ? "" : reason.replaceAll("[\\p{Cntrl}\\s\"]+", " ").strip();
        if (said.isEmpty()) {
            return what;
        }
        return what + " The agent says: \"" + said.substring(0, Math.min(said.length(), LONGEST_REASON)) + "\"";
    }
}
