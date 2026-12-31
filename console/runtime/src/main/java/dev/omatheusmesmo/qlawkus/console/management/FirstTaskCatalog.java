package dev.omatheusmesmo.qlawkus.console.management;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import tools.jackson.databind.JsonNode;

/** The first tasks to suggest: the bundled ones, or only those of the file a distribution names. */
final class FirstTaskCatalog {

    static final String RESOURCE = "META-INF/qlawkus/first-tasks.json";

    /**
     * One suggestion.
     *
     * @param prompt what the button writes in the message box
     * @param tools the tools that can carry it out: one is enough to show it, and one successful call to tick it
     */
    record Entry(String id, String title, String prompt, List<String> tools) {
    }

    private FirstTaskCatalog() {
    }

    static List<Entry> load(Optional<Path> file) {
        var catalog = new JsonCatalog<>("first task", FirstTaskCatalog::entry);
        return file.map(catalog::addFile).orElseGet(() -> catalog.addBundled(RESOURCE)).entries();
    }

    private static Entry entry(JsonNode node) {
        List<String> tools = JsonCatalog.strings(node, "tools");
        if (tools.isEmpty()) {
            throw new IllegalArgumentException("tools must name at least one tool");
        }
        return new Entry(JsonCatalog.text(node, "id"), JsonCatalog.text(node, "title"),
                JsonCatalog.text(node, "prompt"), tools);
    }
}
