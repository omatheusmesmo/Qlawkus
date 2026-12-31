package dev.omatheusmesmo.qlawkus.export;

import java.util.List;

import dev.omatheusmesmo.qlawkus.export.ImportReport.Note;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What became of the statements and the skills the owner picked.
 *
 * @param imported how many facts are new
 * @param proposed the names of the skills that wait for the owner now
 * @param unchanged how many statements and skills the agent had already
 */
public record ForeignResult(int imported, List<String> proposed, int unchanged, List<Note> failed, List<String> notes) {

    public boolean isComplete() {
        return failed.isEmpty();
    }

    /** Written through the tree model, so that a native image needs no registration. */
    public ObjectNode document() {
        ObjectNode document = JsonMapper.shared().createObjectNode().put("complete", isComplete())
                .put("imported", imported).put("unchanged", unchanged);
        proposed.forEach(document.putArray("proposed")::add);
        ImportReport.notes(document, "failed", failed);
        notes.forEach(document.putArray("notes")::add);
        return document;
    }
}
