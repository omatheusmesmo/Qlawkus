package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;
import java.util.List;

/**
 * Reads back one directory of an exported archive. It compares what is there with the stores and says what it would do,
 * without writing, so that a trial run and a real one cannot differ. What the agent already has is never overwritten.
 */
interface ImportPart {

    /** The directory, which is the name of the {@link ExportPart} that wrote it. */
    String name();

    /**
     * @throws ImportRefusedException when an entry cannot be read, which refuses the whole archive
     */
    List<ImportItem> plan(ImportEntries entries) throws IOException;

    /** Runs once everything of this part is saved, and returns what the owner should know about it. */
    default List<String> finish() {
        return List.of();
    }
}
