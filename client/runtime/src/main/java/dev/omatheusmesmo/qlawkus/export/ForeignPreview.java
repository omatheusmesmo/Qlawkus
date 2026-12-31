package dev.omatheusmesmo.qlawkus.export;

import java.util.List;

import dev.omatheusmesmo.qlawkus.export.ImportReport.Note;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What an archive of another agent holds, for the owner to pick from.
 *
 * @param digest names the archive, so that what is picked can only come from the one that was shown
 * @param persona {@code null} when there is none that can come in
 * @param refused what cannot be imported, by its place and never by what it says
 * @param leftOut the files that are not read
 */
public record ForeignPreview(String digest, List<Item> items, PersonaItem persona, List<SkillItem> skills, List<Note> refused,
        List<Note> leftOut) {

    /**
     * @param id names the statement in this archive
     * @param known whether the agent remembers it already
     */
    public record Item(String id, String path, int line, String text, boolean known) {

        String place() {
            return ForeignPreview.place(path, line);
        }
    }

    /** @param known whether it is the persona of this agent already */
    public record PersonaItem(String id, String path, String text, boolean known) {
    }

    /**
     * @param path the folder it is in
     * @param scripts the paths of its scripts
     * @param known whether the agent has it already
     */
    public record SkillItem(String id, String path, String name, String description, List<String> scripts, boolean known) {
    }

    static String place(String path, int line) {
        return path + " line " + line;
    }

    /** Written through the tree model, so that a native image needs no registration. */
    public ObjectNode document() {
        ObjectNode document = JsonMapper.shared().createObjectNode().put("digest", digest);
        ArrayNode all = document.putArray("items");
        items.forEach(item -> all.addObject().put("id", item.id()).put("path", item.path()).put("line", item.line())
                .put("text", item.text()).put("known", item.known()));
        if (persona == null) {
            document.putNull("persona");
        } else {
            document.putObject("persona").put("id", persona.id()).put("path", persona.path()).put("text", persona.text())
                    .put("known", persona.known());
        }
        ArrayNode skillNodes = document.putArray("skills");
        for (SkillItem skill : skills) {
            ObjectNode node = skillNodes.addObject().put("id", skill.id()).put("path", skill.path())
                    .put("name", skill.name()).put("description", skill.description()).put("known", skill.known());
            skill.scripts().forEach(node.putArray("scripts")::add);
        }
        ImportReport.notes(document, "refused", refused);
        ImportReport.notes(document, "leftOut", leftOut);
        return document;
    }
}
