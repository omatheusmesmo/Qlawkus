package dev.omatheusmesmo.qlawkus.console.management;

import jakarta.ws.rs.GET;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;

import dev.omatheusmesmo.qlawkus.dto.EgressView;
import dev.omatheusmesmo.qlawkus.egress.EgressLedger;
import dev.omatheusmesmo.qlawkus.egress.EgressPolicy;
import dev.omatheusmesmo.qlawkus.task.DynamicTaskScheduler;
import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.TemplateInstance;
import io.quarkus.security.Authenticated;
import io.smallrye.common.annotation.Blocking;

/**
 * Serves {@code /console/network}: the hosts the agent itself reached and the ones it was kept from. It only shows them,
 * because the list is read at the start of the agent.
 */
@Path("/console/network")
@Authenticated
@Produces(MediaType.TEXT_HTML)
public class NetworkConsoleResource {

    private final Template pageTemplate;
    private final Template hostsTemplate;
    private final EgressLedger ledger;
    private final EgressPolicy policy;
    private final DynamicTaskScheduler tasks;

    public NetworkConsoleResource(
            @Location("console/network.html") Template pageTemplate,
            @Location("console/network-hosts.html") Template hostsTemplate,
            EgressLedger ledger, EgressPolicy policy, DynamicTaskScheduler tasks) {
        this.pageTemplate = pageTemplate;
        this.hostsTemplate = hostsTemplate;
        this.ledger = ledger;
        this.policy = policy;
        this.tasks = tasks;
    }

    @GET
    @Blocking
    public TemplateInstance page(@HeaderParam("HX-Request") String hxRequest) {
        NetworkView network = NetworkView.of(EgressView.of(ledger, policy), tasks.zone());
        if ("true".equalsIgnoreCase(hxRequest)) {
            return hostsTemplate.data("network", network);
        }
        return pageTemplate.data("active", "network").data("network", network);
    }
}
