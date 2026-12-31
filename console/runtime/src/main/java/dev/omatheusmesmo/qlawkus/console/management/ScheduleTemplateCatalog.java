package dev.omatheusmesmo.qlawkus.console.management;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import tools.jackson.databind.JsonNode;

final class ScheduleTemplateCatalog {
    static final String RESOURCE = "META-INF/qlawkus/schedule-templates.json";
    private static final Map<String, String> CAPABILITIES = Map.of(
            "qlawkus.google.calendar", "Google Calendar", "qlawkus.google.gmail", "Gmail");

    record Entry(String id, String title, String description, String prompt, String time,
            List<String> days, List<String> requires) {
    }

    private ScheduleTemplateCatalog() {
    }

    static List<Entry> load(Optional<Path> customFile) {
        var catalog = new JsonCatalog<>("schedule template", ScheduleTemplateCatalog::entry).addBundled(RESOURCE);
        customFile.ifPresent(catalog::addFile);
        return catalog.entries();
    }

    private static Entry entry(JsonNode node) {
        String time = JsonCatalog.text(node, "time");
        List<String> days = JsonCatalog.strings(node, "days");
        TemplateSchedule.parse(time, days);
        List<String> requires = JsonCatalog.strings(node, "requires");
        if (!requires.stream().allMatch(CAPABILITIES::containsKey)) {
            throw new IllegalArgumentException("unknown required capability");
        }
        return new Entry(JsonCatalog.text(node, "id"), JsonCatalog.text(node, "title"),
                JsonCatalog.text(node, "description"), JsonCatalog.text(node, "prompt"), time, days, requires);
    }

    static String capabilityLabel(String name) {
        return CAPABILITIES.get(name);
    }
}
