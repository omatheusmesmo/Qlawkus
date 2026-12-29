package dev.omatheusmesmo.qlawkus.guard;

import java.util.List;
import java.util.Optional;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import jakarta.inject.Inject;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import dev.omatheusmesmo.qlawkus.approval.UnattendedHolds;
import dev.omatheusmesmo.qlawkus.metrics.AgentMeters;
import dev.omatheusmesmo.qlawkus.tool.access.AccessClass;
import dev.omatheusmesmo.qlawkus.tool.access.DynamicToolAccess;
import dev.omatheusmesmo.qlawkus.tool.access.DynamicToolAccessProvider;
import dev.omatheusmesmo.qlawkus.tool.access.Egress;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessEntry;
import dev.omatheusmesmo.qlawkus.tool.access.ToolAccessRegistry;
import io.quarkus.logging.Log;
import io.quarkus.runtime.StartupEvent;

/**
 * Holds a call that can take data out once the turn has read text someone else wrote. Such text can ask the model to
 * read something private and send it on, and marking it as data only makes the model less likely to obey. A call that
 * writes what a later turn follows is held too, because that turn would start with nothing read. Opening a page
 * and searching are not held here: {@code UnseenAddressGuard} holds an address the model put together, and any other
 * carries nothing the other side does not already have.
 */
@ApplicationScoped
public class ExposureGuard {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final boolean enabled;
    private final OutsideContent outside;
    private final ToolAccessRegistry access;
    private final Iterable<DynamicToolAccessProvider> dynamic;
    private final AgentMeters meters;

    @Inject
    public ExposureGuard(ExposureConfig config, OutsideContent outside, ToolAccessRegistry access,
            Instance<DynamicToolAccessProvider> dynamic, AgentMeters meters) {
        this(config.exposure() == ExposureConfig.Exposure.ASK, outside, access, dynamic, meters);
    }

    public ExposureGuard(boolean enabled, OutsideContent outside, ToolAccessRegistry access,
            Iterable<DynamicToolAccessProvider> dynamic, AgentMeters meters) {
        this.enabled = enabled;
        this.outside = outside;
        this.access = access;
        this.dynamic = dynamic;
        this.meters = meters;
    }

    void warnWhenOff(@Observes StartupEvent start) {
        if (!enabled) {
            Log.warn("qlawkus.guard.exposure is off: a turn that read a web page or an email can send data out and change what "
                    + "later turns follow without asking");
        }
    }

    /** Whether this call has to wait for the owner because of what the turn has read. Counts it when it does. */
    public boolean holds(String toolName, String arguments, Object memoryId) {
        if (!enabled || !(outlivesTheTurn(toolName) || takesDataOut(toolName, arguments))) {
            return false;
        }
        Optional<OutsideContent.Source> source = outside.sinceTheOwnerWrote(memoryId);
        source.ifPresent(read -> UnattendedHolds.recordExposure(meters, toolName, read.tool()));
        return source.isPresent();
    }

    private boolean outlivesTheTurn(String toolName) {
        return access.entry(toolName).filter(ToolAccessEntry::outlivesTheTurn).isPresent();
    }

    private boolean takesDataOut(String toolName, String arguments) {
        Egress egress = access.entry(toolName).map(ToolAccessEntry::egress).orElseGet(() -> remote(toolName));
        return egress.possible() && (egress.onlyWith().isEmpty() || givesAny(arguments, egress.onlyWith()));
    }

    /** A remote tool that only reads still gets its arguments, but it is one the owner connected to read from. */
    private Egress remote(String toolName) {
        for (DynamicToolAccessProvider provider : dynamic) {
            Optional<DynamicToolAccess> classified = provider.classify(toolName);
            if (classified.isPresent()) {
                return classified.get().accessClass() == AccessClass.READ ? Egress.NEVER : Egress.ALWAYS;
            }
        }
        return Egress.ALWAYS;
    }

    private static boolean givesAny(String arguments, List<String> names) {
        try {
            JsonNode given = JSON.readTree(arguments == null ? "" : arguments);
            return names.stream().map(given::path).anyMatch(ExposureGuard::hasValue);
        } catch (JsonProcessingException notJson) {
            return true;
        }
    }

    private static boolean hasValue(JsonNode value) {
        return value.isContainerNode() ? !value.isEmpty() : !value.asText("").isBlank() && !value.isNull();
    }
}
