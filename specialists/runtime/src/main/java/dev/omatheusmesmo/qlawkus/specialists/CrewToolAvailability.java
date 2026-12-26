package dev.omatheusmesmo.qlawkus.specialists;

import java.util.Set;
import java.util.function.Function;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import dev.omatheusmesmo.qlawkus.agent.AgentDeliveryContext;
import dev.omatheusmesmo.qlawkus.agent.ConversationId;
import dev.omatheusmesmo.qlawkus.permission.PermissionPolicy;
import dev.omatheusmesmo.qlawkus.tool.ToolAvailability;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;

/**
 * Keeps the crew tools away from the model while crews are turned off, and offers a crew worker only the
 * tools its grant allows. A tool a worker is not offered is hidden the same way a denied one is. A worker
 * whose grant cannot be found is treated as read-only.
 */
@ApplicationScoped
public class CrewToolAvailability implements ToolAvailability {

    private static final Set<String> TOOLS = Set.of("startCrew", "crewStatus", "cancelCrew", "listCrewTemplates",
            "viewCrewTemplate", "proposeCrewTemplate", "runCrewTemplate", "askOwner", "noteToCrew", "cancelWorker",
            "retryWorker");

    private final SpecialistsConfig.CrewSettings settings;
    private final CrewService crews;
    private final AgentDeliveryContext delivery;
    private final Function<String, AccessClass> classOf;

    @Inject
    CrewToolAvailability(SpecialistsConfig config, CrewService crews, AgentDeliveryContext delivery,
            PermissionPolicy permissions) {
        this(config.crew(), crews, delivery, tool -> permissions.resolve(tool).accessClass());
    }

    CrewToolAvailability(SpecialistsConfig.CrewSettings settings, CrewService crews, AgentDeliveryContext delivery,
            Function<String, AccessClass> classOf) {
        this.settings = settings;
        this.crews = crews;
        this.delivery = delivery;
        this.classOf = classOf;
    }

    @Override
    public boolean isOffered(String toolName) {
        if (!settings.enabled() && TOOLS.contains(toolName)) {
            return false;
        }
        String conversation = delivery.memoryId();
        if ("askOwner".equals(toolName)) {
            if (!settings.enabled() || !ConversationId.isCrew(conversation)) {
                return false;
            }
            CrewGrant grant = crews.grantOf(conversation).orElse(CrewGrant.READ_ONLY);
            return grant.allows(classOf.apply(toolName), toolName);
        }
        if (!ConversationId.isCrew(conversation)) {
            return true;
        }
        CrewGrant grant = crews.grantOf(conversation).orElse(CrewGrant.READ_ONLY);
        return grant.allows(classOf.apply(toolName), toolName);
    }
}
