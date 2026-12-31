package dev.omatheusmesmo.qlawkus.export;

import java.util.List;

import dev.omatheusmesmo.qlawkus.export.ImportReport.Note;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What became of the statements the owner picked.
 *
 * @param unchanged how many the agent remembered already
 */
public record ForeignResult(int imported, int unchanged, List<Note> failed, List<String> notes) {

    public boolean isComplete() {
        return failed.isEmpty();
    }

    /** Written through the tree model, so that a native image needs no registration. */
    public ObjectNode document() {
        ObjectNode document = JsonMapper.shared().createObjectNode().put("complete", isComplete())
                .put("imported", imported).put("unchanged", unchanged);
        ImportReport.notes(document, "failed", failed);
        notes.forEach(document.putArray("notes")::add);
        return document;
    }
}
