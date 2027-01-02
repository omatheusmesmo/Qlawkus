package dev.omatheusmesmo.qlawkus.specialists;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * A specialist as the catalog serves it.
 *
 * @param area the kind of work of a shipped role
 * @param score how the shipped role did, left out when the owner runs other instructions
 * @param shippedChanged the owner edited a shipped role and the shipped instructions have changed since
 * @param defaultOff true when a shipped role starts disabled until the owner turns it on
 * @param tools read-only tools a shipped role uses when run in a crew
 */
@RegisterForReflection
@JsonInclude(JsonInclude.Include.NON_NULL)
record SpecialistView(String id, String description, String instructions, SpecialistsConfig.Tier model,
        boolean enabled, Origin origin, boolean shippedChanged, String area, ShippedScore score, boolean defaultOff,
        List<String> tools) {

    SpecialistView {
        tools = tools == null ? List.of() : List.copyOf(tools);
    }

    /** Where an entry comes from. Derived on every read, never stored. */
    @RegisterForReflection
    enum Origin {
        SHIPPED,
        OWNER,
        OVERRIDDEN
    }

    static SpecialistView owned(SpecialistDefinition definition) {
        return new SpecialistView(definition.id(), definition.description(), definition.instructions(),
                definition.model(), definition.enabled(), Origin.OWNER, false, null, null, false, List.of());
    }

    static SpecialistView shipped(SpecialistDefinition definition, ShippedSpecialist role, Origin origin,
            boolean shippedChanged) {
        return new SpecialistView(definition.id(), definition.description(), definition.instructions(),
                definition.model(), definition.enabled(), origin, shippedChanged, role.area(),
                definition.instructions().equals(role.instructions()) ? role.score() : null,
                !role.enabledByDefault(), role.tools());
    }
}
