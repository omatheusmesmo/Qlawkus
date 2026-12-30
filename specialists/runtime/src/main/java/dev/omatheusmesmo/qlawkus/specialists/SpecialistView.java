package dev.omatheusmesmo.qlawkus.specialists;

import com.fasterxml.jackson.annotation.JsonInclude;

import io.quarkus.runtime.annotations.RegisterForReflection;

/**
 * A specialist as the catalog serves it.
 *
 * @param shippedChanged the owner edited a shipped role and the shipped instructions have changed since
 */
@RegisterForReflection
@JsonInclude(JsonInclude.Include.NON_NULL)
record SpecialistView(String id, String description, String instructions, SpecialistsConfig.Tier model,
        boolean enabled, Origin origin, boolean shippedChanged) {

    /** Where an entry comes from. Derived on every read, never stored. */
    @RegisterForReflection
    enum Origin {
        SHIPPED,
        OWNER,
        OVERRIDDEN
    }

    static SpecialistView of(SpecialistDefinition definition, Origin origin, boolean shippedChanged) {
        return new SpecialistView(definition.id(), definition.description(), definition.instructions(),
                definition.model(), definition.enabled(), origin, shippedChanged);
    }
}
