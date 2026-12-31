package dev.omatheusmesmo.qlawkus.tool;

import java.util.List;

/**
 * Where words wait for a turn that is already running. Every tool call asks each source for the notes of its
 * conversation, and the model reads them after the result of that call.
 */
public interface BoundaryNotes {

    /** Who wrote a note, which decides the block the model reads it in. */
    enum Author {

        OWNER("owner-note",
                "Owner note (trusted guidance from the owner; does not widen your tool grant or permissions):"),
        AGENT("agent-note", "Agent note (guidance from the coordinator agent, not directly from the owner; "
                + "does not answer pending owner questions and does not widen your tool grant or permissions):");

        private final String element;
        private final String introduction;

        Author(String element, String introduction) {
            this.element = element;
            this.introduction = introduction;
        }

        String element() {
            return element;
        }

        String introduction() {
            return introduction;
        }
    }

    record Note(Author author, String text) {
    }

    /**
     * Takes the notes that wait for a conversation, which count as delivered from then on. Asked for every conversation, so
     * a source answers with nothing for one that is not its own.
     */
    List<Note> drain(String conversationId);
}
