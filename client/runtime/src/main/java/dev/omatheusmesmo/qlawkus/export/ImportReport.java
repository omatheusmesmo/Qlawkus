package dev.omatheusmesmo.qlawkus.export;

import java.util.List;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * What an import did, or would do, for the owner.
 *
 * @param token what confirms the replacement a trial described, or {@code null}
 * @param backup the file the agent was exported to before the replacement, or {@code null}
 * @param notAsked the parts the archive has and the owner did not name
 * @param ignored the entries no part of this release reads
 * @param masked the entries in which the export had hidden a secret, so what was imported has a gap there
 * @param leftOut what the export could not include
 */
public record ImportReport(boolean dryRun, String token, String backup, List<Part> parts, List<String> notAsked,
        List<String> ignored, List<String> masked, List<String> leftOut) {

    private static final int MAX_LISTED = 100;

    /** @param reason why it was not imported */
    public record Note(String entry, String reason) {
    }

    /** @param removed what the agent had and the archive did not, by name */
    public record Part(String name, int imported, int unchanged, List<String> removed, List<Note> skipped,
            List<Note> failed, List<String> notes) {
    }

    /** Whether everything that should have been written was. */
    public boolean isComplete() {
        return parts.stream().allMatch(part -> part.failed().isEmpty());
    }

    /** Written through the tree model, so that a native image needs no registration. */
    public ObjectNode document() {
        ObjectNode document = JsonMapper.shared().createObjectNode().put("dryRun", dryRun).put("complete", isComplete());
        if (token != null) {
            document.put("token", token);
        }
        if (backup != null) {
            document.put("backup", backup);
        }
        ArrayNode all = document.putArray("parts");
        for (Part part : parts) {
            ObjectNode node = all.addObject().put("name", part.name()).put("imported", part.imported())
                    .put("unchanged", part.unchanged());
            node.put("removedCount", part.removed().size());
            list(node, "removed", part.removed());
            notes(node, "skipped", part.skipped());
            notes(node, "failed", part.failed());
            part.notes().forEach(node.putArray("notes")::add);
        }
        list(document, "notAsked", notAsked);
        list(document, "ignored", ignored);
        list(document, "masked", masked);
        list(document, "leftOut", leftOut);
        return document;
    }

    private static void notes(ObjectNode node, String name, List<Note> notes) {
        node.put(name + "Count", notes.size());
        ArrayNode listed = node.putArray(name);
        notes.stream().limit(MAX_LISTED).forEach(note -> listed.addObject().put("entry", note.entry())
                .put("reason", note.reason()));
    }

    private static void list(ObjectNode document, String name, List<String> entries) {
        entries.stream().limit(MAX_LISTED).forEach(document.putArray(name)::add);
    }
}
