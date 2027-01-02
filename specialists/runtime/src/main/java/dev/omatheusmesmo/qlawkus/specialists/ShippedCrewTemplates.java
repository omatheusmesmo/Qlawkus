package dev.omatheusmesmo.qlawkus.specialists;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

/**
 * The crew templates the extensions of this build ship, read at build time and recorded into this bean. Read only: an
 * owner who wants to change one copies it into {@link CrewTemplateStore}.
 */
public final class ShippedCrewTemplates {

    static final ShippedCrewTemplates EMPTY = new ShippedCrewTemplates(List.of());

    private final Map<String, ShippedCrewTemplate> templates = new TreeMap<>();

    public ShippedCrewTemplates(List<ShippedCrewTemplate> templates) {
        templates.forEach(template -> this.templates.put(template.id(), template));
    }

    Optional<ShippedCrewTemplate> find(String id) {
        return Optional.ofNullable(templates.get(id));
    }

    Collection<ShippedCrewTemplate> all() {
        return templates.values();
    }
}
