package dev.omatheusmesmo.qlawkus.store;

import dev.omatheusmesmo.qlawkus.dto.FactView;

/** What came of correcting a stored fact. A model that does not answer is not one of these, it is an exception. */
public sealed interface FactUpdate {

    /** The fact now says the new text, under the id that follows from it. */
    record Updated(FactView fact) implements FactUpdate {
    }

    /** The new text is the one the fact has. */
    record Unchanged(FactView fact) implements FactUpdate {
    }

    /** No fact has that id, or it was forgotten while the new text was being embedded. */
    record NotFound() implements FactUpdate {
    }

    /** Another fact, with this id, says the new text already. */
    record Duplicate(String id) implements FactUpdate {
    }

    /** A journal or a transcript, which is a record of what happened. */
    record Uncorrectable() implements FactUpdate {
    }
}
