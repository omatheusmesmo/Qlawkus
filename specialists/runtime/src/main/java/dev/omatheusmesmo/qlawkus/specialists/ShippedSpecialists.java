package dev.omatheusmesmo.qlawkus.specialists;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The roles the extensions of this build ship, read at build time and recorded into this bean. Read only:
 * what the owner changes about one is an entry of {@link SpecialistCatalog}.
 */
public final class ShippedSpecialists {

    private final Map<String, ShippedSpecialist> roles = new TreeMap<>();

    public ShippedSpecialists(List<ShippedSpecialist> roles) {
        roles.forEach(role -> this.roles.put(role.id(), role));
    }

    Optional<ShippedSpecialist> find(String id) {
        return Optional.ofNullable(roles.get(id));
    }

    Collection<ShippedSpecialist> all() {
        return roles.values();
    }
}
