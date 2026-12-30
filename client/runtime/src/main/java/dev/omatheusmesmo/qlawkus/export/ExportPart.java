package dev.omatheusmesmo.qlawkus.export;

import java.io.IOException;

/**
 * One directory of the exported state. A part reads through the stores, never from files or tables, so that an archive
 * does not depend on the backend. An extension adds a part by adding a bean.
 */
public interface ExportPart {

    /** The directory, and the name the manifest and the {@code include} parameter use. */
    String name();

    /** Whether the owner has to ask for this part. */
    default boolean onlyWhenAsked() {
        return false;
    }

    void write(ExportSink sink) throws IOException;
}
