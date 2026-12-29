package dev.omatheusmesmo.qlawkus.tool.shell;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.langchain4j.agent.tool.P;
import dev.langchain4j.agent.tool.Tool;
import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Actor;
import dev.omatheusmesmo.qlawkus.permission.PermissionService.Outcome;
import dev.omatheusmesmo.qlawkus.sandbox.egress.EgressHosts;
import dev.omatheusmesmo.qlawkus.sandbox.egress.EgressStartup;
import dev.omatheusmesmo.qlawkus.tool.ConditionalTool;
import dev.omatheusmesmo.qlawkus.tool.QlawTool;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccess;

/** Lets the model ask the owner for a host its commands cannot reach. It is offered only while a list applies. */
@QlawTool
@ApplicationScoped
public class HostRequestTool implements ConditionalTool {

    private final EgressHosts hosts;

    private final EgressStartup network;

    private final AgentDeliveryContext delivery;

    @Inject
    public HostRequestTool(EgressHosts hosts, EgressStartup network, AgentDeliveryContext delivery) {
        this.hosts = hosts;
        this.network = network;
        this.delivery = delivery;
    }

    @Override
    public boolean isUsable() {
        return network.listApplies();
    }

    @ToolAccess(AccessClass.READ)
    @Tool("Ask the owner to let your commands connect to a host. Commands reach only listed hosts; for any other the "
            + "proxy answers 403 (curl says 'CONNECT tunnel failed') and no other way out works. Ask once, then wait.")
    public String requestHostAccess(
            @P("example.com, *.example.com for every name below it, or example.com:8443 for a port other than 80 and 443") String host,
            @P("What the command needs it for, in one short sentence the owner reads") String reason) {
        AgentDeliveryContext.Snapshot origin = delivery.snapshot();
        Outcome outcome = hosts.propose(host, reason, Actor.model(origin.memoryId(), origin.providerId()), origin);
        return switch (outcome.status()) {
            case PENDING -> "Waiting for the owner (request " + outcome.requestId() + "): " + outcome.message()
                    + ". Commands cannot reach it yet.";
            case UNCHANGED, APPLIED -> outcome.message();
            case REJECTED -> "Not asked: " + outcome.message() + ".";
        };
    }
}
