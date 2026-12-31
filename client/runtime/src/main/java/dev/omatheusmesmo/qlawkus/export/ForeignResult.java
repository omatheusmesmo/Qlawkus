package dev.omatheusmesmo.qlawkus.export;

import java.util.List;

import dev.omatheusmesmo.qlawkus.export.ImportReport.Note;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What became of what the owner picked.
 *
 * @param imported how many facts are new
 * @param persona whether the agent has the persona of the other one now
 * @param proposed the names of the skills that wait for the owner now
 * @param unchanged how much of it the agent had already
 */
public record ForeignResult(int imported, boolean persona, List<String> proposed, int unchanged, List<Note> failed,
        List<String> notes) {

    public boolean isComplete() {
        return failed.isEmpty();
    }

    /** Written through the tree model, so that a native image needs no registration. */
    public ObjectNode document() {
        ObjectNode document = JsonMapper.shared().createObjectNode().put("complete", isComplete())
                .put("imported", imported).put("persona", persona).put("unchanged", unchanged);
        proposed.forEach(document.putArray("proposed")::add);
        ImportReport.notes(document, "failed", failed);
        notes.forEach(document.putArray("notes")::add);
        return document;
    }
}
